"""
Java ↔ Python 内部接口路由。

设计依据：
- RAG内部接口协议（Java↔Python）.md — 全量内部接口定义
- RAG接口设计文档（HTTP-MCP）.md §7-§8 — 内部接口规范

包含：rewrite / rerank / multi_recall / trigger / recover / notify / reconcile / replica / ask / graph
"""

import asyncio
import logging
import re

from fastapi import APIRouter, HTTPException

from app.api.internal.schemas import (
    AskRequest,
    AskResponse,
    EvalExecuteRequest,
    EvalExecuteResponse,
    TuningExecuteRequest,
    TuningExecuteResponse,
    GraphEntitySearchRequest,
    GraphEntitySearchResponse,
    GraphDeleteByItemRequest,
    GraphDeleteByItemResponse,
    GraphDeleteByChunkIdsRequest,
    GraphDeleteByChunkIdsResponse,
    GraphNeighborRequest,
    GraphNeighborResponse,
    GraphSubgraphRequest,
    GraphSubgraphResponse,
    GraphStatsRequest,
    GraphStatsResponse,
    GraphEntityNamesRequest,
    GraphEntityNamesResponse,
    GraphFullGraphRequest,
    GraphFullGraphResponse,
    GraphImpactAnalysisRequest,
    GraphImpactAnalysisResponse,
    RelationshipExpandRequest,
    RelationshipExpandResponse,
    DeclaredGraphQueryRequest,
    DeclaredGraphQueryResponse,
    InferredGraphQueryRequest,
    InferredGraphQueryResponse,
    RelationshipManifestRequest,
    RelationshipReanchorRequest,
    RelationshipSyncRequest,
    RelationshipSyncResponse,
    MultiRecallRequest,
    MultiRecallResponse,
    ReconcileResponse,
    ReconcileRequest,
    ReconcileResultItem,
    ReplicaCountRequest,
    ReplicaCountResponse,
    RecoverTasksRequest,
    RecoverTasksResponse,
    RerankRequest,
    RerankResponse,
    SimilarityCheckRequest,
    SimilarityCheckResponse,
    RewriteRequest,
    RewriteResponse,
    RouteRequest,
    RouteResponse,
    HydeRequest,
    HydeResponse,
    MultiHopRequest,
    MultiHopResponse,
    TaskNotifyRequest,
    TaskNotifyResponse,
    TaskTriggerRequest,
    TaskTriggerResponse,
    ImportPreviewRequest,
    ImportPreviewResponse,
    OcrRequest,
    OcrResponse,
    OcrImageResult,
)
from app.worker.consumer.task_consumer import TaskConsumer
from app.worker.consumer.task_models import TaskRecord, TaskStatus
from app.worker.ingest.import_preview_service import ImportPreviewService
from app.worker.llm.llm_worker import LlmWorker
from app.worker.search_enhance.multi_recall_worker import MultiRecallWorker
from app.worker.search_enhance.rerank_worker import RerankWorker
from app.worker.search_enhance.similarity_check_worker import SimilarityCheckWorker
from app.worker.search_enhance.query_enhancer import get_query_enhancer
from app.worker.search_enhance.rewrite_worker import RewriteWorker


logger = logging.getLogger(__name__)

# 全局后台任务集合，防止 asyncio.create_task 创建的任务被 GC 回收导致 "Task was destroyed but it is pending!" 警告
_background_tasks: set[asyncio.Task] = set()

router = APIRouter(prefix="/internal", tags=["internal"])


def _first_llm_token(answer: str) -> str:
    """剥离 Markdown/标点/空白包装后取首词，供严格白名单分类使用。

    避免用子串判断把 "rag — not direct" 误判为 direct、把 "no, not yes" 误判为 yes。
    """
    text = (answer or "").strip().lower()
    text = text.strip("*_`#~>|[]()<>\"' ")
    parts = re.split(r"[\s,，。;；:：\-—/\\]+", text, maxsplit=1)
    return parts[0].strip("*_`#~>|[]()<>\"'. ") if parts else ""


def _resolve_llm_config(model_params: dict | None) -> dict | None:
    """解析内部增强接口(route/hyde/multihop)的 LLM 配置。

    LLM 模型统一由 Web「系统管理→模型管理」页面配置（kb_model 表），Java 调用时
    通过 model_params 传入（model_name/api_url/api_key/max_tokens）。配置文件不再
    提供 LLM 端点，因此这里只认 model_params；缺失即返回 None，由调用方保守降级。

    Returns:
        dict(api_url, model, api_key, timeout_ms, max_tokens)；未配置返回 None。
    """
    from app.core.config import load_settings

    params = model_params or {}
    model = (params.get("model_name") or "").strip()
    api_url = (params.get("api_url") or "").strip()
    if not model or model.startswith("placeholder-") or not api_url:
        return None
    ms = load_settings().model_services
    max_tokens = params.get("max_tokens") or 64
    return {
        "api_url": api_url,
        "model": model,
        "api_key": params.get("api_key") or None,
        "timeout_ms": ms.llm_timeout_ms,
        "max_tokens": int(max_tokens),
    }


# ================================================================
#  检索增强接口
# ================================================================

@router.post("/search/rewrite", response_model=RewriteResponse)
async def rewrite_query(request: RewriteRequest) -> RewriteResponse:
    logger.info(
        "【查询改写】开始 | trace_id=%s | query=%.100s",
        request.trace_id, request.query,
    )
    worker = RewriteWorker()
    rewritten_query = await worker.rewrite(request.query, trace_id=request.trace_id)

    # 查询增强：问句归一化 + 纠错 + 领域词典 + 同义词扩展（在改写之后、embedding 之前）
    enhancer = get_query_enhancer()
    enhanced_query = enhancer.enhance(
        rewritten_query,
        enable_question_normalize=request.enable_question_normalize,
        enable_correction=request.enable_correction,
        enable_domain_dict=request.enable_domain_dict,
        enable_synonym_expansion=request.enable_synonym_expansion,
        max_synonyms=request.max_synonyms,
    )

    logger.info(
        "【查询改写】完成 | trace_id=%s | 改写前=%.50s | 改写后=%.100s | 增强后=%.150s",
        request.trace_id, request.query[:50], rewritten_query[:100], enhanced_query[:150],
    )
    return RewriteResponse(rewritten_query=rewritten_query, enhanced_query=enhanced_query)


# 查询侧图片 OCR（图文问答模式2）：复用入库侧 vision_ocr.call_vision 的同一套契约，
# 多图并发抽取文字，单图失败/无文字均归一为空串，绝不阻断整批。
@router.post("/search/ocr", response_model=OcrResponse)
async def ocr_images(request: OcrRequest) -> OcrResponse:
    import base64 as _b64
    from app.worker.ingest.vision_ocr import call_vision, normalize_vision_text

    params = request.model_params or {}
    api_url = params.get("api_url") or params.get("apiUrl") or ""
    model = params.get("model") or ""
    api_key = params.get("api_key") or params.get("apiKey")
    timeout = params.get("timeout", 30.0)

    logger.info("【查询侧OCR】开始 | trace_id=%s | images=%d | model=%s",
                request.trace_id, len(request.images), model or "(none)")

    async def ocr_one(index: int, item) -> OcrImageResult:
        try:
            raw = item.base64 or ""
            payload = raw
            mime = (item.mime or "").lower().strip()
            # 解析 data URI 前缀，取 MIME 与纯 base64 内容
            if raw.lower().startswith("data:") and "," in raw:
                header = raw[:raw.index(",")]
                if not mime and ";" in header:
                    mime = header[5:header.index(";")].strip().lower()
                payload = raw[raw.index(",") + 1:]
            image_bytes = _b64.b64decode(payload)
            if not image_bytes:
                return OcrImageResult(index=index, text="", ok=False, error="empty image bytes")
            suffix = mime.split("/")[-1].replace("jpeg", "jpg") if mime else "png"
            raw_text = await call_vision(
                image_bytes=image_bytes,
                filename=f"query_{index}.{suffix}",
                api_url=api_url,
                model=model,
                api_key=api_key,
                timeout=timeout,
            )
            # 端点层再做一次"无文字"归一，确保契约不依赖上游 call_vision 的开关。
            text = normalize_vision_text(raw_text) or ""
            return OcrImageResult(index=index, text=text, ok=True)
        except Exception as e:
            logger.warning("【查询侧OCR】单图失败 | trace_id=%s | index=%d | reason=%s",
                           request.trace_id, index, e)
            return OcrImageResult(index=index, text="", ok=False, error=str(e))

    results = list(await asyncio.gather(
        *(ocr_one(i, item) for i, item in enumerate(request.images))
    ))
    merged = "\n\n".join(r.text for r in results if r.text.strip())
    logger.info("【查询侧OCR】完成 | trace_id=%s | ok=%d/%d | mergedLen=%d",
                request.trace_id, sum(1 for r in results if r.ok), len(results), len(merged))
    return OcrResponse(results=results, merged_text=merged)


# 统一意图路由（§12）：三分类 chat/kb/web 的白名单与保守回退档。
# 保守档固定为 kb（映射兼容字段 route=rag）：判定失败绝不能变成空结果，
# 也不应凭失败顺着联网档引入外部请求——回 kb 走原有知识库链路最安全。
_INTENT_TIERS = ("chat", "kb", "web")
_INTENT_FALLBACK = "kb"

_INTENT_PROMPT = (
    "把用户问题归入且仅归入一个意图档位，只输出一个词：\n"
    "- chat：闲聊、寒暄、情绪表达、指令性闲谈、无需任何外部事实的常识问答；"
    "不需要检索知识库，也不需要联网\n"
    "- kb：询问组织内部/私有知识，如内部制度、流程、产品文档、项目资料、"
    "“我们公司/本部门/我们系统”的专属信息；需要从知识库检索\n"
    "- web：询问外部实时/时效信息，如今天的新闻、当前天气、最新政策、"
    "股价汇率、近期事件、公开网页内容；知识库不可能覆盖，需要联网搜索\n"
    "判定规则：\n"
    "1. 内部私有信息优先 kb，即使措辞像问事实（“我们的报销标准是多少”→kb）。\n"
    "2. 明确依赖“当前/今天/最新/实时”的外部事实才选 web；"
    "一般性常识（“水的沸点”）选 chat。\n"
    "3. 拿不准时选 kb，不要选 web 或 chat。\n"
)


def _intent_to_route(intent: str | None) -> str:
    """把三档意图映射到兼容的二分类 route 字段。

    chat→direct（跳过检索）；kb/web→rag（都进入检索编排，由 Java 侧区分来源）。
    """
    return "direct" if intent == "chat" else "rag"


@router.post("/search/route", response_model=RouteResponse)
async def route_query(request: RouteRequest) -> RouteResponse:
    """查询路由：二分类 direct/rag（默认）或统一意图三分类 chat/kb/web。

    - 调用方显式传 intent 时直接回显，跳过 LLM（显式指定优先）。
    - 分类失败或 LLM 未配置时保守返回 kb（兼容字段 route=rag），不影响现有链路。
    """
    from app.core.config import load_settings
    from app.infra.model_clients import LLMClient

    # 显式指定优先：不消耗一次 LLM 调用，也不受 LLM 配置状态影响
    if request.intent in _INTENT_TIERS:
        logger.info(
            "【查询路由】显式意图 | trace_id=%s | intent=%s | query=%.60s",
            request.trace_id, request.intent, request.query[:60],
        )
        return RouteResponse(
            route=_intent_to_route(request.intent),
            intent=request.intent,
            reason="explicit",
        )

    llm_cfg = _resolve_llm_config(request.model_params)
    if llm_cfg is None:
        logger.info("【查询路由】LLM 未配置(未传 model_params)，保守返回 kb | trace_id=%s", request.trace_id)
        if request.mode == "intent":
            return RouteResponse(route="rag", intent=_INTENT_FALLBACK, reason="llm_unavailable")
        return RouteResponse(route="rag", reason="llm_unavailable")

    if request.mode == "intent":
        prompt = (
            _INTENT_PROMPT
            + f"问题：{request.query}\n"
            + "输出（chat、kb 或 web）："
        )
    else:
        prompt = (
            "判断用户问题是否需要从知识库检索专业知识，只输出一个词：\n"
            "- direct：闲聊、寒暄、常识性问题，不需要检索知识库\n"
            "- rag：需要从知识库检索专业知识才能准确回答\n"
            f"问题：{request.query}\n"
            "输出（direct 或 rag）："
        )
    client = LLMClient(
        api_url=llm_cfg["api_url"],
        model=llm_cfg["model"],
        api_key=llm_cfg["api_key"],
        timeout_ms=llm_cfg["timeout_ms"],
        max_tokens=llm_cfg["max_tokens"],
    )
    try:
        result = await client.generate(prompt)
        answer = (result.get("answer") or "").strip().lower()
        token = _first_llm_token(answer)
        if request.mode == "intent":
            intent = token if token in _INTENT_TIERS else _INTENT_FALLBACK
            logger.info(
                "【查询路由】意图分类完成 | trace_id=%s | intent=%s | query=%.60s",
                request.trace_id, intent, request.query[:60],
            )
            return RouteResponse(
                route=_intent_to_route(intent),
                intent=intent,
                reason=answer[:200],
            )
        route = "direct" if token == "direct" else "rag"
        logger.info(
            "【查询路由】分类完成 | trace_id=%s | route=%s | query=%.60s",
            request.trace_id, route, request.query[:60],
        )
        return RouteResponse(route=route, reason=answer[:200])
    except Exception as e:
        logger.warning("【查询路由】分类失败，保守返回 kb | trace_id=%s | %s", request.trace_id, e)
        if request.mode == "intent":
            return RouteResponse(route="rag", intent=_INTENT_FALLBACK, reason="classification_failed")
        return RouteResponse(route="rag", reason="classification_failed")
    finally:
        await client.close()


@router.post("/search/hyde", response_model=HydeResponse)
async def hyde(request: HydeRequest) -> HydeResponse:
    """HyDE 假设文档：LLM 根据 query 生成一段假设答案文档，用假设文档做向量检索。

    失败或 LLM 未配置时返回空假设文档，调用方回退原始 query 检索。
    """
    from app.core.config import load_settings
    from app.infra.model_clients import LLMClient

    llm_cfg = _resolve_llm_config(request.model_params)
    if llm_cfg is None:
        logger.info("【HyDE】LLM 未配置(未传 model_params)，跳过 | trace_id=%s", request.trace_id)
        return HydeResponse(hypothetical_doc="")
    # 假设文档上限 200 字，默认 64 tokens 会截断中文；至少留 256 tokens。
    llm_cfg["max_tokens"] = max(int(llm_cfg.get("max_tokens") or 0), 256)

    prompt = (
        "请根据下面的问题，写一段简短、信息密集的假设答案文档（类似知识库中的一段说明）。"
        "不要回答不知道，不要反问，直接给出最可能的相关描述，控制在 200 字以内。\n"
        f"问题：{request.query}\n"
        "假设文档："
    )
    client = LLMClient(
        api_url=llm_cfg["api_url"],
        model=llm_cfg["model"],
        api_key=llm_cfg["api_key"],
        timeout_ms=llm_cfg["timeout_ms"],
        max_tokens=llm_cfg["max_tokens"],
    )
    try:
        result = await client.generate(prompt)
        doc = (result.get("answer") or "").strip()
        logger.info(
            "【HyDE】假设文档生成完成 | trace_id=%s | len=%d | query=%.60s",
            request.trace_id, len(doc), request.query[:60],
        )
        return HydeResponse(hypothetical_doc=doc)
    except Exception as e:
        logger.warning("【HyDE】假设文档生成失败，回退原 query | trace_id=%s | %s", request.trace_id, e)
        return HydeResponse(hypothetical_doc="")
    finally:
        await client.close()


@router.post("/search/multihop", response_model=MultiHopResponse)
async def multihop(request: MultiHopRequest) -> MultiHopResponse:
    """多跳问题识别：LLM 判断问题是否需要综合多篇文档/实体关系才能回答。

    失败或 LLM 未配置时保守返回 False（按普通问题处理）。
    """
    from app.core.config import load_settings
    from app.infra.model_clients import LLMClient

    llm_cfg = _resolve_llm_config(request.model_params)
    if llm_cfg is None:
        logger.info("【多跳识别】LLM 未配置(未传 model_params)，保守返回 False | trace_id=%s", request.trace_id)
        return MultiHopResponse(is_multihop=False, reason="llm_unavailable")

    prompt = (
        "判断下面的问题是否是多跳问题，只输出一个词：\n"
        "- yes：需要综合多个文档、多个实体或它们之间的关系才能回答（例如涉及 A 与 B 的关联、依赖、影响链）\n"
        "- no：单点事实问题，一段文档即可回答\n"
        f"问题：{request.query}\n"
        "输出（yes 或 no）："
    )
    client = LLMClient(
        api_url=llm_cfg["api_url"],
        model=llm_cfg["model"],
        api_key=llm_cfg["api_key"],
        timeout_ms=llm_cfg["timeout_ms"],
        max_tokens=llm_cfg["max_tokens"],
    )
    try:
        result = await client.generate(prompt)
        answer = (result.get("answer") or "").strip().lower()
        is_multihop = _first_llm_token(answer) == "yes"
        logger.info(
            "【多跳识别】分类完成 | trace_id=%s | is_multihop=%s | query=%.60s",
            request.trace_id, is_multihop, request.query[:60],
        )
        return MultiHopResponse(is_multihop=is_multihop, reason=answer[:200])
    except Exception as e:
        logger.warning("【多跳识别】分类失败，保守返回 False | trace_id=%s | %s", request.trace_id, e)
        return MultiHopResponse(is_multihop=False, reason="classification_failed")
    finally:
        await client.close()


@router.post("/search/rerank", response_model=RerankResponse)
async def rerank(request: RerankRequest) -> RerankResponse:
    logger.info(
        "【重排序】开始 | trace_id=%s | 候选数=%d | query=%.60s",
        request.trace_id, len(request.candidates), request.query[:60],
    )
    worker = RerankWorker()
    # 优先使用 Java 传来的 model_params，回退到 effective_config_version
    knowledge_base_config = {}
    if request.model_params:
        knowledge_base_config["reranker_model"] = request.model_params.get("model_name")
        if request.model_params.get("api_url"):
            knowledge_base_config["reranker_api_url"] = request.model_params["api_url"]
        if request.model_params.get("api_key"):
            knowledge_base_config["reranker_api_key"] = request.model_params["api_key"]
        if request.model_params.get("max_tokens"):
            knowledge_base_config["reranker_max_tokens"] = request.model_params["max_tokens"]
        if request.model_params.get("ext_config"):
            knowledge_base_config["reranker_ext_config"] = request.model_params["ext_config"]
    else:
        knowledge_base_config = {"reranker_model": request.effective_config_version or "placeholder-rerank-model"}
    candidates = await worker.rerank(
        request.query,
        request.candidates,
        knowledge_base_config=knowledge_base_config,
        trace_id=request.trace_id,
    )
    logger.info(
        "【重排序】完成 | trace_id=%s | 输出数=%d",
        request.trace_id, len(candidates),
    )
    return RerankResponse(total=len(candidates), candidates=candidates)


@router.post("/search/similarity-check", response_model=SimilarityCheckResponse)
async def similarity_check(request: SimilarityCheckRequest) -> SimilarityCheckResponse:
    """L3 影子模式：文档相似度预检（只报告、不拦截、不写库）。

    失败/降级一律返回 degraded=true + 空 matches，绝不抛错阻断上传主流程。
    """
    logger.info(
        "【L3影子比对】开始 | trace_id=%s | kb_id=%s | threshold=%.2f | text_len=%d",
        request.trace_id, request.kb_id, request.threshold, len(request.text or ""),
    )
    worker = SimilarityCheckWorker()
    result = await worker.check(
        text=request.text,
        kb_id=request.kb_id,
        exclude_item_id=request.exclude_item_id,
        threshold=request.threshold,
        top_k=request.top_k,
        embedding_config=request.embedding_config,
        trace_id=request.trace_id,
    )
    return SimilarityCheckResponse(
        matches=result.get("matches") or [],
        total=int(result.get("total") or 0),
        degraded=bool(result.get("degraded")),
        reason=result.get("reason") or "",
    )


# ================================================================
#  任务调度接口（供 Java 控制面调用）
# ================================================================

@router.post("/tasks/trigger", response_model=TaskTriggerResponse)
async def trigger_tasks(request: TaskTriggerRequest) -> TaskTriggerResponse:
    consumer = TaskConsumer()
    if request.direct_task:
        logger.info(
            "【任务触发】直连模式 | trace_id=%s | caller=%s",
            request.trace_id, request.caller,
        )
        task = TaskRecord.from_dict(request.direct_task)
        result = await consumer.consume(task, worker_id=request.worker_id, trace_id=request.trace_id)
        return TaskTriggerResponse(mode="direct", triggered_count=1, results=[result])

    if request.task_code:
        logger.info(
            "【任务触发】单任务模式 | trace_id=%s | task_code=%s",
            request.trace_id, request.task_code,
        )
        task_payload = await consumer._mysql_client.get_task(request.task_code)
        if task_payload is None:
            raise HTTPException(status_code=404, detail=f"task not found: {request.task_code}")
        result = await consumer.consume(TaskRecord.from_dict(task_payload), worker_id=request.worker_id, trace_id=request.trace_id)
        return TaskTriggerResponse(mode="single", triggered_count=1, results=[result])

    logger.info(
        "【任务触发】轮询模式 | trace_id=%s | limit=%d",
        request.trace_id, request.limit,
    )
    results = await consumer.poll_once()
    if request.limit < len(results):
        results = results[: request.limit]
    return TaskTriggerResponse(mode="poll", triggered_count=len(results), results=results)


@router.post("/tasks/recover", response_model=RecoverTasksResponse)
async def recover_tasks(request: RecoverTasksRequest) -> RecoverTasksResponse:
    """回收长时间无心跳的 processing 任务，供 Java 定时补偿调度器调用。"""
    logger.info(
        "【任务回收】开始扫描超时任务 | 超时阈值=%ds",
        request.stale_timeout_seconds,
    )
    consumer = TaskConsumer()
    recovered = await consumer.recover_stale_tasks(timeout_seconds=request.stale_timeout_seconds)
    logger.info(
        "【任务回收】完成 | 回收数=%d",
        len(recovered),
    )
    return RecoverTasksResponse(
        recovered_count=len(recovered),
        recovered=recovered,
    )


@router.post("/tasks/notify", response_model=TaskNotifyResponse)
async def notify_task(request: TaskNotifyRequest) -> TaskNotifyResponse:
    """fire-and-forget 通知：收到 task_code 后立刻返回，后台异步执行任务，完成后回调 Java。"""
    logger.info(
        "【任务通知】收到Java通知 | trace_id=%s | task_code=%s",
        request.trace_id, request.task_code,
    )
    consumer = TaskConsumer()
    task_payload = await consumer._mysql_client.get_task(request.task_code)
    if task_payload is None:
        logger.warning("【任务通知】任务不存在 | task_code=%s", request.task_code)
        raise HTTPException(status_code=404, detail=f"task not found: {request.task_code}")
    task = TaskRecord.from_dict(task_payload)

    # 任务状态由 TaskConsumer 的条件认领、心跳与恢复器统一维护。通知接口不直接
    # 重写 processing/failed/cancelled 状态，否则可覆盖仍持有执行权的 Worker。
    if task.task_status.value == "processing":
        logger.info("【任务通知】跳过（正在执行中）| task_code=%s", request.task_code)
        return TaskNotifyResponse(accepted=True, task_code=request.task_code, message="already processing")

    if task.task_status.value in ("failed", "cancelled"):
        logger.info(
            "【任务通知】跳过终态任务，等待显式重试/补偿 | task_code=%s | status=%s",
            request.task_code, task.task_status.value,
        )
        return TaskNotifyResponse(accepted=True, task_code=request.task_code, message="already terminal")

    if task.task_status.value == "success":
        logger.info(
            "【任务通知】跳过（已完成）| task_code=%s",
            request.task_code,
        )
        return TaskNotifyResponse(accepted=True, task_code=request.task_code, message="already success")

    logger.info(
        "【任务通知】已受理，后台异步执行 | task_code=%s | task_type=%s",
        request.task_code, task.task_type.value,
    )
    # 后台异步执行，不阻塞 HTTP 响应
    bg_task = asyncio.create_task(_execute_and_callback(consumer, task, trace_id=request.trace_id))
    _background_tasks.add(bg_task)
    bg_task.add_done_callback(_background_tasks.discard)
    return TaskNotifyResponse(accepted=True, task_code=request.task_code, message="accepted")


async def _execute_and_callback(consumer: TaskConsumer, task: TaskRecord, trace_id: str | None = None) -> None:
    """后台执行任务并通过 java_gateway 回调结果。"""
    try:
        await consumer.consume(task, trace_id=trace_id)
    except Exception:
        logger.exception("【任务通知】后台执行异常 | trace_id=%s | task_code=%s", trace_id, task.task_code)


# ================================================================
#  LLM 问答 & 多路召回
# ================================================================

@router.post("/search/ask", response_model=AskResponse)
async def ask(request: AskRequest) -> AskResponse:
    logger.info(
        "【LLM问答】开始 | trace_id=%s | query=%.60s | 上下文数=%d",
        request.trace_id, request.query[:60], len(request.context),
    )
    worker = LlmWorker()
    # 优先使用 Java 传来的 model_params，回退到 .env 默认
    knowledge_base_config = {}
    if request.model_params:
        knowledge_base_config["llm_model"] = request.model_params.get("model_name")
        if request.model_params.get("api_url"):
            knowledge_base_config["llm_api_url"] = request.model_params["api_url"]
        if request.model_params.get("api_key"):
            knowledge_base_config["llm_api_key"] = request.model_params["api_key"]
        if request.model_params.get("max_tokens"):
            knowledge_base_config["llm_max_tokens"] = request.model_params["max_tokens"]
        if request.model_params.get("ext_config"):
            knowledge_base_config["llm_ext_config"] = request.model_params["ext_config"]
    result = await worker.ask(
        query=request.query,
        context=request.context,
        knowledge_base_config=knowledge_base_config or None,
        trace_id=request.trace_id,
    )
    logger.info(
        "【LLM问答】完成 | trace_id=%s | 回答长度=%d",
        request.trace_id, len(result.get("answer", "")),
    )
    return AskResponse(answer=result.get("answer", ""), prompt=result.get("prompt"))


@router.post("/search/multi_recall", response_model=MultiRecallResponse)
async def multi_recall(request: MultiRecallRequest) -> MultiRecallResponse:
    logger.info(
        "【多路召回】开始 | trace_id=%s | mode=%s | kb_ids=%s | top_k=%d | query=%.60s",
        request.trace_id, request.search_mode, request.kb_ids, request.top_k, request.query[:60],
    )
    worker = MultiRecallWorker()
    filters = [f.model_dump() for f in request.filters] if request.filters else None
    results = await worker.recall(
        query=request.query,
        kb_ids=request.kb_ids or None,
        search_mode=request.search_mode,
        top_k=request.top_k,
        trace_id=request.trace_id,
        filters=filters,
    )
    logger.info(
        "【多路召回】完成 | trace_id=%s | 返回结果数=%d",
        request.trace_id, len(results),
    )
    return MultiRecallResponse(total=len(results), results=results)


@router.post("/preview/import", response_model=ImportPreviewResponse)
async def preview_import(request: ImportPreviewRequest) -> ImportPreviewResponse:
    """导入前真实解析预览：复用与正式入库一致的解析/清洗/分块/质量链路，但不落库。"""
    import base64

    logger.info(
        "【导入预览】开始 | trace_id=%s | preview_id=%s | kb_id=%s | parse_mode=%s | 文件=%s",
        request.trace_id, request.preview_id, request.kb_id, request.parse_mode, request.file_name,
    )
    service = ImportPreviewService()
    try:
        raw_bytes: bytes | None = None
        if request.raw_bytes_base64:
            try:
                raw_bytes = base64.b64decode(request.raw_bytes_base64)
            except Exception as exc:
                return ImportPreviewResponse(
                    accepted=False,
                    preview_id=request.preview_id,
                    error_code="PREVIEW_DECODE_FAILED",
                    error_summary="文件内容解码失败",
                )
        result_summary = await service.preview(
            parse_mode=request.parse_mode,
            filename=request.file_name,
            raw_text=request.raw_text,
            raw_bytes=raw_bytes,
            runtime_config=request.runtime_config,
        )
        logger.info(
            "【导入预览】完成 | preview_id=%s | decision=%s | chunks=%d",
            request.preview_id,
            result_summary.get("decision"),
            result_summary.get("chunks", {}).get("estimatedCount"),
        )
        return ImportPreviewResponse(
            accepted=True,
            preview_id=request.preview_id,
            result_summary=result_summary,
        )
    except Exception as exc:
        logger.exception("【导入预览】失败 | preview_id=%s", request.preview_id)
        return ImportPreviewResponse(
            accepted=False,
            preview_id=request.preview_id,
            error_code="PREVIEW_FAILED",
            error_summary="解析预览失败，请重试",
        )


# ================================================================
#  GraphRAG 知识图谱检索接口 — 供 Java 控制面调用
# ================================================================

async def _delete_graph_nodes(
    *, item_id: str | None = None, chunk_ids: list[str] | None = None
) -> tuple[int, int]:
    """删除 Neo4j 图节点并清理孤儿实体向量，返回 (deleted_chunks, orphan_entities_deleted)。"""
    from app.infra.neo4j_client import Neo4jClient
    from app.infra.vector_store import create_vector_store
    from app.core.config import load_settings

    settings = load_settings()
    if not (settings.pipeline.enable_graph_rag and settings.neo4j.enabled):
        logger.warning("【GraphRAG】图删除跳过（GraphRAG 未启用）| item_id=%s chunk_ids=%s", item_id, chunk_ids)
        return 0, 0

    neo4j = Neo4jClient(settings.neo4j)
    scope = f"item_id={item_id}" if item_id is not None else f"chunk_ids={chunk_ids or []}"
    graph_error: Exception | None = None
    close_error: Exception | None = None
    result: dict = {}
    try:
        if item_id is not None:
            result = await neo4j.delete_by_item_id(item_id)
        else:
            result = await neo4j.delete_by_chunk_ids(chunk_ids or [])
    except Exception as exc:
        graph_error = exc
    finally:
        try:
            await neo4j.close()
        except Exception as exc:
            close_error = exc
            logger.exception("【GraphRAG】Neo4j 连接关闭失败 | %s", scope)

    if graph_error is not None:
        logger.error(
            "【GraphRAG】图删除失败 | %s",
            scope,
            exc_info=(type(graph_error), graph_error, graph_error.__traceback__),
        )
        raise graph_error

    orphan_entities = list(result.get("orphan_entities") or [])
    orphan_deleted = 0
    qdrant_error: Exception | None = None
    qdrant_close_error: Exception | None = None
    if orphan_entities:
        qdrant = create_vector_store(settings)
        try:
            orphan_deleted = await qdrant.delete_entities_by_ids(orphan_entities)
        except Exception as exc:
            qdrant_error = exc
        finally:
            try:
                await qdrant.close()
            except Exception as exc:
                qdrant_close_error = exc
                logger.exception("【GraphRAG】Qdrant 连接关闭失败 | %s", scope)

    if qdrant_error is not None:
        logger.error(
            "【GraphRAG】孤儿实体向量删除失败 | %s | entities=%d",
            scope,
            len(orphan_entities),
            exc_info=(type(qdrant_error), qdrant_error, qdrant_error.__traceback__),
        )
        raise qdrant_error
    if close_error is not None:
        raise close_error
    if qdrant_close_error is not None:
        raise qdrant_close_error

    return result.get("deleted_chunks", 0), orphan_deleted


@router.post("/graph/delete-by-item", response_model=GraphDeleteByItemResponse)
async def graph_delete_by_item(request: GraphDeleteByItemRequest) -> GraphDeleteByItemResponse:
    """按 item_id 删除 Neo4j 图数据 + 孤儿实体向量。

    供 Java 对账调度器兜底调用：Neo4j 图清理失败写入补偿记录后，
    Java 定时扫描并同步重放删除。
    """
    logger.info("【GraphRAG】按 item 删除图数据 | trace_id=%s | item_id=%s", request.trace_id, request.item_id)
    try:
        deleted_chunks, orphan_deleted = await _delete_graph_nodes(item_id=request.item_id)
    except Exception as exc:
        logger.warning(
            "【GraphRAG】按 item 删除图数据失败，返回503 | trace_id=%s | item_id=%s | error=%s",
            request.trace_id, request.item_id, str(exc)[:200],
        )
        raise HTTPException(status_code=503, detail="graph cleanup temporarily unavailable") from exc
    return GraphDeleteByItemResponse(
        item_id=request.item_id,
        deleted_chunks=deleted_chunks,
        orphan_entities_deleted=orphan_deleted,
    )


@router.post("/graph/delete-by-chunk-ids", response_model=GraphDeleteByChunkIdsResponse)
async def graph_delete_by_chunk_ids(request: GraphDeleteByChunkIdsRequest) -> GraphDeleteByChunkIdsResponse:
    """按 chunk_ids 删除 Neo4j 图数据 + 孤儿实体向量（单分块精确删除补偿）。

    供 Java 对账调度器兜底调用：单分块删除图清理失败写入补偿记录后，
    Java 定时扫描并同步重放精确范围删除，避免按 item_id 过度删除同文档其他分块。
    """
    logger.info("【GraphRAG】按 chunk_ids 删除图数据 | trace_id=%s | chunk_ids=%s", request.trace_id, request.chunk_ids)
    try:
        deleted_chunks, orphan_deleted = await _delete_graph_nodes(chunk_ids=request.chunk_ids)
    except Exception as exc:
        logger.warning(
            "【GraphRAG】按 chunk_ids 删除图数据失败，返回503 | trace_id=%s | chunk_ids=%s | error=%s",
            request.trace_id, request.chunk_ids, str(exc)[:200],
        )
        raise HTTPException(status_code=503, detail="graph cleanup temporarily unavailable") from exc
    return GraphDeleteByChunkIdsResponse(
        deleted_chunks=deleted_chunks,
        orphan_entities_deleted=orphan_deleted,
    )


@router.post("/search/graph/entity_search", response_model=GraphEntitySearchResponse)
async def graph_entity_search(request: GraphEntitySearchRequest) -> GraphEntitySearchResponse:
    """实体锚定检索：按实体名查找 Neo4j 中关联的分块。
    供 Java 端 SearchDomainService 做第四路 GraphRAG 召回。
    """
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】实体锚定检索 | kb_ids=%s | entities=%s | top_k=%d",
        request.kb_ids, request.entity_names, request.top_k,
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        results = await neo4j.search_entity_chunks(
            kb_ids=request.kb_ids,
            entity_names=request.entity_names,
            top_k=request.top_k,
        )
        logger.info("【GraphRAG】实体锚定检索完成 | hits=%d", len(results))
        return GraphEntitySearchResponse(total=len(results), results=results)
    except Exception as e:
        logger.warning("【GraphRAG】实体锚定检索失败 | %s", e)
        return GraphEntitySearchResponse(total=0, results=[])


@router.post("/search/graph/neighbors", response_model=GraphNeighborResponse)
async def graph_neighbors(request: GraphNeighborRequest) -> GraphNeighborResponse:
    """图遍历邻居扩展：从给定实体出发做 N-hop 扩展，返回邻居 + 关联分块。
    用于检索结果中的实体关联推荐。
    """
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】邻居扩展 | entity=%s | kb_id=%s | hops=%d",
        request.entity_name, request.kb_id, request.hops,
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        neighbors = await neo4j.expand_neighbors(
            entity_name=request.entity_name,
            kb_id=request.kb_id,
            hops=request.hops,
        )
        # 收集扩展到的所有实体名
        expanded_names = {request.entity_name}
        for n in neighbors:
            if n.get("neighbor_name"):
                expanded_names.add(n["neighbor_name"])
            if n.get("mid_entity"):
                expanded_names.add(n["mid_entity"])

        # 用扩展后的实体名检索关联分块
        chunks = await neo4j.get_expanded_chunks(
            kb_ids=[request.kb_id],
            entity_names=list(expanded_names),
            top_k=request.top_k,
        )
        logger.info(
            "【GraphRAG】邻居扩展完成 | neighbors=%d | chunks=%d",
            len(neighbors), len(chunks),
        )
        return GraphNeighborResponse(neighbors=neighbors, chunks=chunks)
    except Exception as e:
        logger.warning("【GraphRAG】邻居扩展失败 | %s", e)
        return GraphNeighborResponse(neighbors=[], chunks=[])


@router.post("/search/graph/subgraph", response_model=GraphSubgraphResponse)
async def graph_subgraph(request: GraphSubgraphRequest) -> GraphSubgraphResponse:
    """局部子图检索：从多个实体出发做 N-hop 扩展，返回结构化子图。

    供 Java 端按 query 中命中的实体名提取局部图，用于多跳/关系类问题的图证据补充。
    """
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】子图检索 | trace_id=%s | kb_id=%s | entities=%s | hops=%d",
        request.trace_id, request.kb_id, request.entity_names, request.hops,
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        subgraph = await neo4j.subgraph(
            kb_id=request.kb_id,
            entity_names=request.entity_names,
            hops=request.hops,
            top_k=request.top_k,
        )
        return GraphSubgraphResponse(
            nodes=subgraph["nodes"],
            edges=subgraph["edges"],
            chunks=subgraph["chunks"],
            graph_text=subgraph.get("graph_text", ""),
        )
    except Exception as e:
        logger.warning("【GraphRAG】子图检索失败 | %s", e)
        return GraphSubgraphResponse(nodes=[], edges=[], chunks=[], graph_text="")


@router.post("/search/graph/stats", response_model=GraphStatsResponse)
async def graph_stats(request: GraphStatsRequest) -> GraphStatsResponse:
    """查询指定知识库的知识图谱统计信息。"""
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】图谱统计 | kb_id=%s | source_kind=%s | namespace=%s",
        request.kb_id, request.source_kind, request.source_namespace or "-",
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        stats = await neo4j.graph_stats(
            kb_id=request.kb_id,
            source_kind=request.source_kind,
            source_namespace=request.source_namespace,
        )
        return GraphStatsResponse(
            kb_id=request.kb_id,
            entity_count=stats.get("entity_count", 0),
            relation_count=stats.get("relation_count", 0),
            relation_type_count=stats.get("relation_type_count", 0),
        )
    except Exception as e:
        logger.warning("【GraphRAG】图谱统计失败 | %s", e)
        return GraphStatsResponse(
            kb_id=request.kb_id,
            entity_count=0,
            relation_count=0,
            relation_type_count=0,
        )


@router.post("/search/graph/entity_names", response_model=GraphEntityNamesResponse)
async def graph_entity_names(request: GraphEntityNamesRequest) -> GraphEntityNamesResponse:
    """实体名补全：供前端「知识图谱」预设问法选择实体，不暴露 Cypher 或图库细节。"""
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        entities = await neo4j.list_entity_names(
            kb_id=request.kb_id, keyword=request.keyword, limit=request.limit,
        )
        return GraphEntityNamesResponse(entities=entities)
    except Exception as e:
        logger.warning("【GraphRAG】实体名补全失败 | %s", e)
        return GraphEntityNamesResponse(entities=[])


@router.post("/search/graph/impact_analysis", response_model=GraphImpactAnalysisResponse)
async def graph_impact_analysis(request: GraphImpactAnalysisRequest) -> GraphImpactAnalysisResponse:
    """影响分析：从指定实体出发做 BFS 图遍历，分析变更影响范围。
    影响等级由 impact_rules 规则匹配决定，深度衰减：HIGH→MEDIUM→LOW。
    """
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】影响分析 | kb_id=%s | entity=%s | max_depth=%d | rules=%d",
        request.kb_id, request.entity_name, request.max_depth, len(request.impact_rules),
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        impact_rules = [rule.model_dump() for rule in request.impact_rules]
        result = await neo4j.impact_analysis(
            entity_name=request.entity_name,
            kb_id=request.kb_id,
            impact_rules=impact_rules,
            max_depth=request.max_depth,
        )
        return GraphImpactAnalysisResponse(
            direct=result.get("direct", []),
            high=result.get("high", []),
            medium=result.get("medium", []),
            low=result.get("low", []),
        )
    except Exception as e:
        logger.warning("【GraphRAG】影响分析失败 | %s", e)
        return GraphImpactAnalysisResponse(direct=[], high=[], medium=[], low=[])


@router.post("/search/graph/full_graph", response_model=GraphFullGraphResponse)
async def graph_full_graph(request: GraphFullGraphRequest) -> GraphFullGraphResponse:
    """返回知识库的完整图谱数据（所有实体节点+关系边），供前端 vis-network 可视化。"""
    from app.infra.neo4j_client import Neo4jClient
    from app.core.config import load_settings

    logger.info(
        "【GraphRAG】全图查询 | kb_id=%s | source_kind=%s | namespace=%s",
        request.kb_id, request.source_kind, request.source_namespace or "-",
    )
    settings = load_settings()
    neo4j = Neo4jClient(settings.neo4j)
    try:
        data = await neo4j.full_graph(
            kb_id=request.kb_id,
            source_kind=request.source_kind,
            source_namespace=request.source_namespace,
        )
        return GraphFullGraphResponse(nodes=data["nodes"], edges=data["edges"])
    except Exception as e:
        logger.warning("【GraphRAG】全图查询失败 | %s", e)
        return GraphFullGraphResponse(nodes=[], edges=[])


# ================================================================
#  声明式关系同步与关系增强检索 — 仅供 Java 控制面调用
# ================================================================

def _relationship_worker():
    from app.core.config import load_settings
    from app.infra.neo4j_client import Neo4jClient
    from app.worker.ingest.declared_graph_worker import DeclaredGraphWorker

    settings = load_settings()
    return settings, DeclaredGraphWorker(
        Neo4jClient(settings.neo4j),
        batch_size=settings.pipeline.relationship_sync_batch_size,
    )


def _allowed_values(values: list[str] | None) -> set[str] | None:
    return set(values) if values else None


@router.post("/relationship-sources/validate", response_model=RelationshipSyncResponse)
async def validate_relationship_source(request: RelationshipManifestRequest) -> RelationshipSyncResponse:
    """验证 manifest；不产生 Neo4j 写入。"""
    from app.worker.ingest.declared_graph_worker import DeclaredGraphValidationError

    try:
        _, worker = _relationship_worker()
        plan = worker.validate(
            request.manifest,
            allowed_entity_types=_allowed_values(request.allowed_entity_types),
            allowed_relation_types=_allowed_values(request.allowed_relation_types),
        )
        return RelationshipSyncResponse(**await worker.sync(plan, dry_run=True))
    except DeclaredGraphValidationError as exc:
        logger.warning("【声明关系】manifest 校验失败 | source=%s | error=%s", request.manifest.source_namespace, str(exc))
        return RelationshipSyncResponse(
            accepted=False,
            kb_id=request.manifest.kb_id,
            source_namespace=request.manifest.source_namespace,
            source_ref=request.manifest.source_ref,
            version=request.manifest.version,
            errors=[str(exc)],
        )


@router.post("/relationship-sources/sync", response_model=RelationshipSyncResponse)
async def sync_relationship_source(request: RelationshipSyncRequest) -> RelationshipSyncResponse:
    """同步已校验的 declared 数据；失败返回受控报告，不影响正文索引链路。"""
    from app.worker.ingest.declared_graph_worker import DeclaredGraphValidationError

    try:
        logger.info(
            "【声明关系】同步请求 | run_id=%s | trace_id=%s | dry_run=%s",
            request.run_id,
            request.trace_id,
            request.dry_run,
        )
        settings, worker = _relationship_worker()
        if not (
            settings.pipeline.enable_relationship_expansion
            and settings.pipeline.enable_graph_rag
            and settings.neo4j.enabled
        ):
            return RelationshipSyncResponse(
                accepted=False,
                dry_run=request.dry_run,
                kb_id=request.manifest.kb_id,
                source_namespace=request.manifest.source_namespace,
                source_ref=request.manifest.source_ref,
                version=request.manifest.version,
                errors=["relationship expansion is disabled"],
            )
        plan = worker.validate(
            request.manifest,
            allowed_entity_types=_allowed_values(request.allowed_entity_types),
            allowed_relation_types=_allowed_values(request.allowed_relation_types),
        )
        return RelationshipSyncResponse(**await worker.sync(plan, dry_run=request.dry_run))
    except DeclaredGraphValidationError as exc:
        logger.warning("【声明关系】同步请求校验失败 | error=%s", str(exc))
        return RelationshipSyncResponse(accepted=False, errors=[str(exc)])
    except Exception as exc:
        logger.warning("【声明关系】同步失败，正文链路不受影响 | error=%s", str(exc))
        return RelationshipSyncResponse(accepted=False, errors=["graph sync failed"])


@router.post("/relationship-sources/reanchor", response_model=RelationshipSyncResponse)
async def reanchor_relationship_source(request: RelationshipReanchorRequest) -> RelationshipSyncResponse:
    """仅重建当前 declared 实体到既有 Chunk 的锚点，不替换实体、关系或 inferred 图。

    仅当关系增强、GraphRAG 与 Neo4j 均启用时执行；校验、前置条件或图服务异常均转为受控报告，
    从而不影响正文索引和普通检索链路。
    """
    from app.worker.ingest.declared_graph_worker import DeclaredGraphValidationError

    try:
        settings, worker = _relationship_worker()
        if not (
            settings.pipeline.enable_relationship_expansion
            and settings.pipeline.enable_graph_rag
            and settings.neo4j.enabled
        ):
            return RelationshipSyncResponse(
                accepted=False,
                kb_id=request.manifest.kb_id,
                source_namespace=request.manifest.source_namespace,
                source_ref=request.manifest.source_ref,
                version=request.manifest.version,
                errors=["relationship expansion is disabled"],
            )
        plan = worker.validate(
            request.manifest,
            allowed_entity_types=_allowed_values(request.allowed_entity_types),
            allowed_relation_types=_allowed_values(request.allowed_relation_types),
        )
        return RelationshipSyncResponse(**await worker.reanchor(plan))
    except DeclaredGraphValidationError as exc:
        logger.warning("【声明关系】补锚请求校验失败 | error=%s", str(exc))
        return RelationshipSyncResponse(accepted=False, errors=[str(exc)])
    except Exception as exc:
        logger.warning("【声明关系】补锚失败 | error=%s", str(exc))
        return RelationshipSyncResponse(accepted=False, errors=["graph reanchor failed"])


@router.post("/search/graph/declared-query", response_model=DeclaredGraphQueryResponse)
async def declared_graph_query(request: DeclaredGraphQueryRequest) -> DeclaredGraphQueryResponse:
    """执行固定、只读的声明式图查询；处理面故障必须与真实空路径保持可区分。"""
    from app.core.config import load_settings
    from app.infra.neo4j_client import Neo4jClient

    logger.info(
        "【声明图查询】开始 | trace_id=%s | kb_id=%s | namespace=%s | query=%.80s | analysis_goal=%s | "
        "max_hops=%d | node_limit=%d | edge_limit=%d | path_limit=%d | evidence_limit=%d | "
        "need_evidence=%s | allowed_relations=%s",
        request.trace_id, request.kb_id, request.source_namespace, request.query, request.analysis_goal,
        request.max_hops, request.node_limit, request.edge_limit, request.path_limit,
        request.evidence_limit, request.need_evidence, request.allowed_relations,
    )
    settings = load_settings()
    if not (
        settings.pipeline.enable_relationship_expansion
        and settings.pipeline.enable_graph_rag
        and settings.neo4j.enabled
    ):
        logger.warning(
            "【声明图查询】跳过（声明图查询未启用）| trace_id=%s | kb_id=%s",
            request.trace_id, request.kb_id,
        )
        return DeclaredGraphQueryResponse(errors=["declared graph query is disabled"])
    try:
        result = await Neo4jClient(settings.neo4j).declared_graph_query(
            kb_id=request.kb_id,
            source_namespace=request.source_namespace,
            query=request.query,
            analysis_goal=request.analysis_goal,
            max_hops=request.max_hops,
            node_limit=request.node_limit,
            edge_limit=request.edge_limit,
            path_limit=request.path_limit,
            evidence_limit=request.evidence_limit if request.need_evidence else 0,
            allowed_relations=request.allowed_relations,
        )
        if not request.need_evidence:
            result["evidence"] = []
        if not result.get("nodes") and not result.get("unresolved_terms"):
            result.setdefault("warnings", []).append("未发现与所选实体存在的声明式关系路径。")
        logger.info(
            "【声明图查询】完成 | trace_id=%s | candidates=%d | nodes=%d | edges=%d | paths=%d | evidence=%d | "
            "unresolved_terms=%d | selected=%s | truncated=%s | errors=%s",
            request.trace_id, len(result.get("candidates") or []), len(result.get("nodes") or []),
            len(result.get("edges") or []), len(result.get("paths") or []), len(result.get("evidence") or []),
            len(result.get("unresolved_terms") or []),
            (result.get("selected_entity") or {}).get("external_id") or (result.get("selected_entity") or {}).get("name"),
            result.get("truncated"), result.get("errors"),
        )
        return DeclaredGraphQueryResponse(**result)
    except Exception as exc:
        logger.exception(
            "【声明图查询】处理面失败 | trace_id=%s | kb_id=%s | namespace=%s | query=%.80s",
            request.trace_id, request.kb_id, request.source_namespace, request.query,
        )
        raise HTTPException(status_code=503, detail="declared graph query processing failed") from exc


@router.post("/search/graph/inferred-query", response_model=InferredGraphQueryResponse)
async def inferred_graph_query(request: InferredGraphQueryRequest) -> InferredGraphQueryResponse:
    """执行固定、只读的自动抽取图查询；返回仅供复核的参考线索。"""
    from app.core.config import load_settings
    from app.infra.neo4j_client import Neo4jClient

    logger.info(
        "【自动抽取图查询】开始 | trace_id=%s | kb_id=%s | query=%.80s | analysis_goal=%s | "
        "max_hops=%d | node_limit=%d | edge_limit=%d | path_limit=%d | evidence_limit=%d | need_evidence=%s",
        request.trace_id, request.kb_id, request.query, request.analysis_goal,
        request.max_hops, request.node_limit, request.edge_limit, request.path_limit,
        request.evidence_limit, request.need_evidence,
    )
    settings = load_settings()
    if not (settings.pipeline.enable_graph_rag and settings.neo4j.enabled):
        logger.warning(
            "【自动抽取图查询】跳过（自动抽取图查询未启用）| trace_id=%s | kb_id=%s",
            request.trace_id, request.kb_id,
        )
        return InferredGraphQueryResponse(errors=["inferred graph query is disabled"])
    try:
        result = await Neo4jClient(settings.neo4j).inferred_graph_query(
            kb_id=request.kb_id,
            query=request.query,
            analysis_goal=request.analysis_goal,
            max_hops=request.max_hops,
            node_limit=request.node_limit,
            edge_limit=request.edge_limit,
            path_limit=request.path_limit,
            evidence_limit=request.evidence_limit if request.need_evidence else 0,
        )
        if not request.need_evidence:
            result["evidence"] = []
        if not result.get("nodes") and not result.get("unresolved_terms"):
            result.setdefault("warnings", []).append("未发现与所选实体存在的自动抽取图关联路径。")
        logger.info(
            "【自动抽取图查询】完成 | trace_id=%s | candidates=%d | nodes=%d | edges=%d | paths=%d | evidence=%d | "
            "unresolved_terms=%d | selected=%s | truncated=%s | errors=%s",
            request.trace_id, len(result.get("candidates") or []), len(result.get("nodes") or []),
            len(result.get("edges") or []), len(result.get("paths") or []), len(result.get("evidence") or []),
            len(result.get("unresolved_terms") or []),
            (result.get("selected_entity") or {}).get("name"),
            result.get("truncated"), result.get("errors"),
        )
        return InferredGraphQueryResponse(**result)
    except Exception as exc:
        logger.exception(
            "【自动抽取图查询】处理面失败 | trace_id=%s | kb_id=%s | query=%.80s",
            request.trace_id, request.kb_id, request.query,
        )
        raise HTTPException(status_code=503, detail="inferred graph query processing failed") from exc


@router.post("/search/graph/relationship-expand", response_model=RelationshipExpandResponse)
async def relationship_expand(request: RelationshipExpandRequest) -> RelationshipExpandResponse:
    """对声明图进行受限 1–2 跳扩展；异常统一降级为空候选。"""
    from app.core.config import load_settings
    from app.infra.neo4j_client import Neo4jClient

    settings = load_settings()
    if not (
        settings.pipeline.enable_relationship_expansion
        and settings.pipeline.enable_graph_rag
        and settings.neo4j.enabled
    ):
        return RelationshipExpandResponse()
    try:
        records = await Neo4jClient(settings.neo4j).relationship_expand(
            kb_ids=request.kb_ids,
            source_namespace=request.source_namespace,
            anchor_external_ids=request.anchor_entity_ids,
            max_hops=min(request.max_hops, settings.pipeline.relationship_max_hops),
            neighbor_limit=min(request.neighbor_limit, settings.pipeline.relationship_neighbor_limit),
            chunk_limit=min(request.chunk_limit, settings.pipeline.relationship_chunk_limit),
            allowed_relations=request.allowed_relations,
        )
        candidates: list[dict] = []
        for record in records:
            for chunk in record.get("chunks", []):
                if not chunk.get("chunk_id"):
                    continue
                candidates.append({
                    **chunk,
                    "source": "relationship",
                    "anchor": record.get("anchor_external_id", ""),
                    "relation": record.get("relations", []),
                    "hop": record.get("hop", 0),
                    "path": [record.get("anchor_external_id", ""), record.get("target_external_id", "")],
                })
        max_candidates = min(request.neighbor_limit, settings.pipeline.relationship_neighbor_limit)
        return RelationshipExpandResponse(
            candidates=candidates[:max_candidates],
            truncated=len(candidates) > max_candidates,
        )
    except Exception as exc:
        logger.warning("【声明关系】关系扩展失败，降级为空候选 | error=%s", str(exc))
        return RelationshipExpandResponse()


@router.post("/reconcile/single", response_model=ReplicaCountResponse)
async def reconcile_single(request: ReplicaCountRequest) -> ReplicaCountResponse:
    """对比单个 item 在 MySQL / OpenSearch / 向量库三方的副本一致性。

    先做计数对比，再做 chunk_id 集合级对比（同数不同块也能发现）；
    集合列举不可用（内存降级/超上限/异常）时自动回退为仅计数对比。
    """
    from app.infra.mysql_client import MySQLClient
    from app.infra.storage import OpenSearchClient
    from app.infra.vector_store import create_vector_store
    from app.core.config import load_settings

    settings = load_settings()
    mysql = MySQLClient(
        host=settings.mysql.host,
        port=settings.mysql.port,
        database=settings.mysql.database,
        username=settings.mysql.username,
        password=settings.mysql.password,
        connect_timeout_seconds=settings.mysql.connect_timeout_seconds,
        enabled=settings.mysql.enabled,
    )
    opensearch = OpenSearchClient(
        host=settings.search.host,
        port=settings.search.port,
        username=settings.search.username,
        password=settings.search.password,
        chunk_index=settings.search.chunk_index,
        timeout_ms=settings.search.timeout_ms,
        use_ssl=settings.search.use_ssl,
        enabled=settings.search.enabled,
    )
    qdrant = create_vector_store(settings)

    return await _reconcile_one_item(request.item_id, mysql, opensearch, qdrant)


async def _reconcile_one_item(item_id: str, mysql, opensearch, qdrant) -> ReplicaCountResponse:
    """单个 item 的三端副本一致性检查：计数对比 + chunk_id 集合级对比。"""
    from app.core.replica_diff import diff_replica_sets

    mysql_count = await mysql.count_active_chunks(item_id)
    es_count = await opensearch.count_docs_by_item(item_id)
    qdrant_count = await qdrant.count_points_by_item(item_id)
    counts_consistent = mysql_count == es_count == qdrant_count

    set_diff = {
        "set_comparable": False,
        "consistent": True,
        "missing_in_es": [],
        "extra_in_es": [],
        "missing_in_vector": [],
        "extra_in_vector": [],
    }
    try:
        mysql_ids = await mysql.list_active_chunk_ids(item_id)
        es_ids = await opensearch.list_chunk_ids_by_item(item_id)
        vector_ids = await qdrant.list_chunk_ids_by_item(item_id)
        if mysql_ids is not None and es_ids is not None and vector_ids is not None:
            set_diff = diff_replica_sets(mysql_ids, es_ids, vector_ids)
    except Exception as exc:  # noqa: BLE001
        logger.warning("【一致性巡检】集合级对比失败，回退计数结论 | item_id=%s | error=%s", item_id, exc)

    consistent = counts_consistent and set_diff["consistent"]
    if not consistent:
        logger.warning(
            "【一致性巡检】不一致 | item_id=%s | MySQL=%d ES=%d Qdrant=%d | 集合级=%s | "
            "缺ES=%s | 多ES=%s | 缺向量=%s | 多向量=%s",
            item_id, mysql_count, es_count, qdrant_count, set_diff["set_comparable"],
            set_diff["missing_in_es"], set_diff["extra_in_es"],
            set_diff["missing_in_vector"], set_diff["extra_in_vector"],
        )

    return ReplicaCountResponse(
        item_id=item_id,
        mysql_chunks=mysql_count,
        opensearch_docs=es_count,
        qdrant_points=qdrant_count,
        consistent=consistent,
        set_level_checked=bool(set_diff["set_comparable"]),
        missing_in_es=set_diff["missing_in_es"],
        extra_in_es=set_diff["extra_in_es"],
        missing_in_vector=set_diff["missing_in_vector"],
        extra_in_vector=set_diff["extra_in_vector"],
    )


@router.post("/reconcile/batch", response_model=ReconcileResponse)
async def reconcile_batch(request: ReconcileRequest) -> ReconcileResponse:
    """批量一致性巡检：对比指定 item ID 列表的三方数据。
    供 Java Scheduler 每次巡检一批 items，发现不一致的返回给 Java 侧创建 reindex 任务。
    """
    from app.infra.mysql_client import MySQLClient
    from app.infra.storage import OpenSearchClient
    from app.infra.vector_store import create_vector_store
    from app.core.config import load_settings

    settings = load_settings()
    mysql = MySQLClient(
        host=settings.mysql.host,
        port=settings.mysql.port,
        database=settings.mysql.database,
        username=settings.mysql.username,
        password=settings.mysql.password,
        connect_timeout_seconds=settings.mysql.connect_timeout_seconds,
        enabled=settings.mysql.enabled,
    )
    opensearch = OpenSearchClient(
        host=settings.search.host,
        port=settings.search.port,
        username=settings.search.username,
        password=settings.search.password,
        chunk_index=settings.search.chunk_index,
        timeout_ms=settings.search.timeout_ms,
        use_ssl=settings.search.use_ssl,
        enabled=settings.search.enabled,
    )
    qdrant = create_vector_store(settings)

    items = []
    consistent_count = 0
    inconsistent_count = 0

    for item_id in request.item_ids:
        result = await _reconcile_one_item(item_id, mysql, opensearch, qdrant)
        if result.consistent:
            consistent_count += 1
        else:
            inconsistent_count += 1
        items.append(ReconcileResultItem(
            item_id=item_id,
            mysql_chunks=result.mysql_chunks,
            opensearch_docs=result.opensearch_docs,
            qdrant_points=result.qdrant_points,
            consistent=result.consistent,
            set_level_checked=result.set_level_checked,
            missing_in_es=result.missing_in_es,
            extra_in_es=result.extra_in_es,
            missing_in_vector=result.missing_in_vector,
            extra_in_vector=result.extra_in_vector,
        ))

    logger.info(
        "【一致性巡检】批次完成 | 总数=%d | 一致=%d | 不一致=%d",
        len(request.item_ids), consistent_count, inconsistent_count,
    )

    return ReconcileResponse(
        total=len(request.item_ids),
        consistent_count=consistent_count,
        inconsistent_count=inconsistent_count,
        items=items,
    )


# ================================================================
#  评测体系接口（§8.19 Phase 4）
# ================================================================

@router.post("/eval/execute", response_model=EvalExecuteResponse)
async def eval_execute(request: EvalExecuteRequest) -> EvalExecuteResponse:
    """fire-and-forget 评测执行：收到任务后立刻返回，后台异步逐用例检索+计算指标，
    完成后通过 JavaGateway POST 回调 Java /internal/rag/eval/callback。
    """
    logger.info(
        "【评测通知】收到Java触发 | trace_id=%s | task_code=%s | kb_id=%s | cases=%d",
        request.trace_id, request.task_code, request.kb_id, len(request.cases),
    )

    if not request.cases:
        logger.warning("【评测通知】无用例，直接回调失败 | task_code=%s", request.task_code)
        bg_task = asyncio.create_task(_eval_execute_empty(request.task_code))
    else:
        payload = {
            "task_code": request.task_code,
            "dataset_id": request.dataset_id,
            "kb_id": request.kb_id,
            "eval_config": request.eval_config,
            "cases": [c.model_dump() for c in request.cases],
        }
        bg_task = asyncio.create_task(_eval_execute_and_callback(payload))

    _background_tasks.add(bg_task)
    bg_task.add_done_callback(_background_tasks.discard)
    return EvalExecuteResponse(accepted=True, task_code=request.task_code, message="accepted")


async def _eval_execute_and_callback(payload: dict) -> None:
    """后台执行评测任务并回调 Java。"""
    from app.worker.eval.eval_runner import EvalRunner

    runner = EvalRunner()
    try:
        result = await runner.run(payload)
        delivered = result.get("callbackDelivered", False)
        if delivered:
            logger.info("【评测通知】后台执行+回调完成 | task_code=%s", payload.get("task_code"))
        else:
            logger.error(
                "【评测通知】回调失败 | task_code=%s | error=%s",
                payload.get("task_code"), result.get("callbackError", "unknown"),
            )
    except Exception:
        logger.exception(
            "【评测通知】后台执行异常 | task_code=%s", payload.get("task_code"),
        )
    finally:
        await runner.close()


async def _eval_execute_empty(task_code: str) -> None:
    """无用例时的快速失败回调。"""
    from app.worker.eval.eval_runner import EvalRunner

    runner = EvalRunner()
    try:
        await runner._callback_failed(task_code, "无用例数据")
    except Exception:
        logger.exception("【评测通知】空用例回调异常 | task_code=%s", task_code)
    finally:
        await runner.close()


# ================================================================
#  参数微调实验接口（评测设计文档 §10 三期）
# ================================================================

@router.post("/tuning/execute", response_model=TuningExecuteResponse)
async def tuning_execute(request: TuningExecuteRequest) -> TuningExecuteResponse:
    """fire-and-forget 微调执行：收到任务后立刻返回，后台异步参数搜索，
    完成后通过 JavaGateway POST 回调 Java /internal/rag/tuning/callback。
    """
    logger.info(
        "【微调通知】收到Java触发 | trace_id=%s | task_code=%s | kb_id=%s | n_trials=%d | cases=%d",
        request.trace_id, request.task_code, request.kb_id, request.n_trials, len(request.cases),
    )

    payload = {
        "task_code": request.task_code,
        "dataset_id": request.dataset_id,
        "kb_id": request.kb_id,
        "search_space": request.search_space,
        "n_trials": request.n_trials,
        "cases": [c.model_dump() for c in request.cases],
    }
    bg_task = asyncio.create_task(_tuning_execute_and_callback(payload))
    _background_tasks.add(bg_task)
    bg_task.add_done_callback(_background_tasks.discard)
    return TuningExecuteResponse(accepted=True, task_code=request.task_code, message="accepted")


async def _tuning_execute_and_callback(payload: dict) -> None:
    """后台执行微调任务并回调 Java。"""
    from app.worker.tuning.tuning_runner import TuningRunner

    runner = TuningRunner()
    try:
        result = await runner.run(payload)
        if result.get("success"):
            logger.info("【微调通知】后台执行+回调完成 | task_code=%s", payload.get("task_code"))
        else:
            logger.error(
                "【微调通知】回调失败 | task_code=%s | error=%s",
                payload.get("task_code"), result.get("error", "unknown"),
            )
    except Exception:
        logger.exception(
            "【微调通知】后台执行异常 | task_code=%s", payload.get("task_code"),
        )
    finally:
        await runner.close()
