"""
评测执行器。

接收 Java 侧传来的评测任务 payload，逐用例调用 MultiRecallWorker 执行检索，
计算逐用例指标（recall@k、MRR、nDCG），聚合后 POST 回 Java /internal/rag/eval/callback。
"""

import asyncio
import json
import logging
import time
import uuid
from typing import Any

import httpx

from app.core.config import load_settings
from app.infra.java_gateway import _build_gw_auth_token
from app.worker.eval.metrics import (
    compute_aggregate_metrics,
    mrr,
    ndcg_at_k,
    recall_at_k,
    recall_source_contribution,
    zero_result_rate,
)
from app.worker.eval.portable_eval import aggregate as portable_aggregate
from app.worker.eval.portable_eval import evaluate_case as evaluate_anchor_case
from app.worker.eval.portable_eval import norm as portable_norm
from app.worker.search_enhance.multi_recall_worker import MultiRecallWorker

logger = logging.getLogger(__name__)

# 默认计算的 k 值列表
_DEFAULT_K_VALUES = [5, 10]


class EvalRunner:
    """评测执行器。

    使用方式：
        runner = EvalRunner()
        await runner.run(payload)
    """

    def __init__(self) -> None:
        settings = load_settings()
        self._base_url = settings.java_gateway.base_url.rstrip("/")
        self._timeout_ms = settings.java_gateway.timeout_ms
        self._max_retries = max(settings.java_gateway.max_retries, 1)
        self._gw_sys_id = settings.java_gateway.gw_sys_id
        self._gw_access_key_secret = settings.java_gateway.gw_access_key_secret
        # 共享 httpx 连接池，复用 TCP/TLS 连接
        self._client = httpx.AsyncClient(
            timeout=self._timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )

    async def close(self) -> None:
        """关闭共享连接池。"""
        await self._client.aclose()

    # ------------------------------------------------------------------
    #  public API
    # ------------------------------------------------------------------

    async def run(self, payload: dict) -> dict:
        """执行评测任务主流程。

        Args:
            payload: Java 传来的任务数据，格式：
                {
                    "task_code": "EVAL-xxx",
                    "dataset_id": 1,
                    "kb_id": 10,
                    "eval_config": "{...}",       # JSON 字符串，可包含 search_mode, top_k 等覆盖
                    "cases": [
                        {
                            "case_id": 100,
                            "question": "...",
                            "expected_doc_ids": "[...]",    # JSON 数组字符串
                            "expected_chunk_ids": "[...]"   # JSON 数组字符串
                        }
                    ]
                }

        Returns:
            dict: 回调结果
        """
        task_code = payload.get("task_code", "unknown")
        kb_id = payload.get("kb_id")
        cases: list[dict] = payload.get("cases", [])

        logger.info(
            "【评测执行】开始 | task_code=%s | kb_id=%s | total_cases=%d",
            task_code, kb_id, len(cases),
        )

        if not cases:
            logger.warning("【评测执行】无用例，直接回调 | task_code=%s", task_code)
            return await self._callback_failed(task_code, "无用例数据")

        # 解析 eval_config（JSON 字符串）
        eval_config = self._parse_eval_config(payload.get("eval_config"))

        # anchor 模式（gold-portable 语义锚点）：走系统无关的 eval_core 口径
        if eval_config.get("eval_mode") == "anchor":
            return await self._run_anchor(
                task_code=task_code,
                cases=cases,
                kb_id=kb_id,
                eval_config=eval_config,
            )

        # 逐用例执行检索 + 计算指标
        per_case_results: list[dict] = []
        worker = MultiRecallWorker()
        kb_ids = [str(kb_id)] if kb_id else None
        search_mode = eval_config.get("search_mode", "hybrid")
        top_k = eval_config.get("top_k", 20)

        for idx, case in enumerate(cases):
            case_id = case.get("case_id")
            question = case.get("question", "")
            if not question:
                logger.warning("【评测执行】跳过空问题用例 | case_id=%s", case_id)
                continue

            try:
                case_result = await self._evaluate_one(
                    worker=worker,
                    case=case,
                    kb_ids=kb_ids,
                    search_mode=search_mode,
                    top_k=top_k,
                    trace_id=task_code,
                )
                per_case_results.append(case_result)
                logger.info(
                    "【评测执行】用例完成 [%d/%d] | case_id=%s | recall@5=%.3f | mrr=%.3f",
                    idx + 1, len(cases), case_id,
                    case_result.get("recall@5", 0.0),
                    case_result.get("mrr", 0.0),
                )
            except Exception:
                logger.exception(
                    "【评测执行】用例异常 [%d/%d] | case_id=%s",
                    idx + 1, len(cases), case_id,
                )
                per_case_results.append({
                    "case_id": case_id,
                    "error": True,
                    "error_message": "用例执行异常",
                })

        # 聚合指标
        metric_summary = compute_aggregate_metrics(per_case_results, _DEFAULT_K_VALUES)

        # 组包回调 Java
        return await self._callback_completed(
            task_code=task_code,
            total_cases=len(cases),
            completed_cases=len(per_case_results),
            metric_summary=metric_summary,
            case_results=per_case_results,
        )

    # ------------------------------------------------------------------
    #  anchor（语义锚点）模式评测
    # ------------------------------------------------------------------

    async def _run_anchor(
        self,
        task_code: str,
        cases: list[dict],
        kb_id: Any,
        eval_config: dict,
    ) -> dict:
        """anchor 模式：用 gold-portable 的语义锚点评测，口径与 eval-kit 命令行一致。

        gold_config 由 Java 侧从 dataset.goldConfigJson 合并进 eval_config 传入，
        含 anchors / documents / matching 三块全局数据。命中判定与 chunkNo/itemId 无关：
        fingerprint ∈ norm(hit.text) 或相似度 >= 阈值，且 hit.doc == anchor.doc。
        """
        gold_config = eval_config.get("gold_config") or {}
        anchors = self._as_dict(gold_config.get("anchors"))
        documents = self._as_dict(gold_config.get("documents"))
        matching = self._as_dict(gold_config.get("matching"))
        sim_threshold = matching.get("simThreshold") or matching.get("similarity_threshold")
        if sim_threshold is not None:
            try:
                import app.worker.eval.portable_eval as portable
                portable.SIM_THRESHOLD = float(sim_threshold)
            except (TypeError, ValueError):
                pass

        # item_id(str) -> 逻辑文档键（gold documents 的值里含 item_id 与 old_letter）
        doc_index: dict[str, str] = {}
        for logical_key, meta in documents.items():
            if not isinstance(meta, dict):
                continue
            item_id = meta.get("item_id")
            if item_id is not None:
                doc_index[str(item_id)] = logical_key

        top_k = eval_config.get("top_k", 10)
        search_mode = eval_config.get("search_mode", "hybrid")
        kb_ids = [str(kb_id)] if kb_id else None
        worker = MultiRecallWorker()
        results: list[dict] = []

        for idx, case in enumerate(cases):
            question = case.get("question", "")
            case_id = case.get("case_id")
            if not question:
                continue
            try:
                t0 = time.perf_counter()
                hits = await worker.recall(
                    query=question,
                    kb_ids=kb_ids,
                    search_mode=search_mode,
                    top_k=top_k,
                    trace_id=task_code,
                )
                latency_ms = int((time.perf_counter() - t0) * 1000)
                unified_hits = self._to_unified_hits(hits, doc_index)
                anchor_def = self._as_dict(case.get("anchor_json"))
                anchor_case = {
                    "id": case.get("case_key") or str(case_id),
                    "q": question,
                    "cat": anchor_def.get("cat", "unknown"),
                    "expected": anchor_def.get("expected") or [],
                    "forbidden": anchor_def.get("forbidden") or [],
                    "scope": anchor_def.get("scope") or [],
                }
                per_case = evaluate_anchor_case(anchor_case, unified_hits, anchors, k=top_k)
                per_case["case_id"] = case_id
                per_case["latency_ms"] = latency_ms
                # 兼容既有回调转换器（认 recall@5/10、mrr、ndcg@5/10）
                per_case["recall@5"] = per_case.get("r5", 0.0)
                per_case["recall@10"] = per_case.get("r10", 0.0)
                per_case["ndcg@5"] = per_case.get("ndcg", 0.0)
                per_case["ndcg@10"] = per_case.get("ndcg", 0.0)
                # anchor 原生判定（hit / forbidden_hit / r5 / r10）随 drilldown 展示
                per_case["answer_metrics_json"] = json.dumps(
                    {
                        "evalMode": "anchor",
                        "hit": per_case.get("hit"),
                        "forbiddenHit": per_case.get("forbidden_hit"),
                        "hasForbidden": per_case.get("has_forbidden"),
                        "r5": per_case.get("r5"),
                        "r10": per_case.get("r10"),
                        "mrr": per_case.get("mrr"),
                        "ndcg": per_case.get("ndcg"),
                        "expectedAnchors": anchor_def.get("expected") or [],
                    },
                    ensure_ascii=False,
                )
                results.append(per_case)
                logger.info(
                    "【评测·anchor】用例完成 [%d/%d] | case_id=%s | hit=%s | r10=%.3f",
                    idx + 1, len(cases), case_id, per_case.get("hit"), per_case.get("r10", 0.0),
                )
            except Exception:
                logger.exception("【评测·anchor】用例异常 [%d/%d] | case_id=%s", idx + 1, len(cases), case_id)
                results.append({"case_id": case_id, "error": True, "error_message": "anchor 用例执行异常"})

        report = portable_aggregate(results)
        return await self._callback_completed(
            task_code=task_code,
            total_cases=len(cases),
            completed_cases=len(results),
            metric_summary=report,
            case_results=results,
        )

    @staticmethod
    def _as_dict(raw: Any) -> dict:
        """把 JSON 字符串或对象统一成 dict。"""
        if raw is None:
            return {}
        if isinstance(raw, dict):
            return raw
        if isinstance(raw, str):
            try:
                parsed = json.loads(raw)
                return parsed if isinstance(parsed, dict) else {}
            except json.JSONDecodeError:
                return {}
        return {}

    @staticmethod
    def _to_unified_hits(hits: list[dict], doc_index: dict[str, str]) -> list[dict]:
        """多路召回 hit -> eval_core 统一 hit：doc / text / rank。

        - doc 由 item_id 经 gold documents 映射得到逻辑键；映射不到则留 None（该 hit 不会命中任何 anchor）。
        - text 用 chunk_text（融合后的完整正文，snippet 截断会让指纹落空）。
        """
        out: list[dict] = []
        for i, h in enumerate(hits or [], start=1):
            item = str(h.get("item_id") or "")
            out.append({
                "doc": doc_index.get(item),
                "text": h.get("chunk_text") or "",
                "score": h.get("fused_score", h.get("score")),
                "rank": i,
            })
        return out

    # ------------------------------------------------------------------
    #  逐用例评测（id 模式）
    # ------------------------------------------------------------------

    async def _evaluate_one(
        self,
        worker: MultiRecallWorker,
        case: dict,
        kb_ids: list[str] | None,
        search_mode: str,
        top_k: int,
        trace_id: str | None,
    ) -> dict:
        """对单个用例执行检索并计算指标。"""
        question = case.get("question", "")
        case_id = case.get("case_id")
        expected_doc_ids = self._parse_json_list(case.get("expected_doc_ids"))
        expected_chunk_ids = self._parse_json_list(case.get("expected_chunk_ids"))

        # 检索
        t0 = time.perf_counter()
        hits = await worker.recall(
            query=question,
            kb_ids=kb_ids,
            search_mode=search_mode,
            top_k=top_k,
            trace_id=trace_id,
        )
        latency_ms = int((time.perf_counter() - t0) * 1000)

        # 提取召回的 chunk_id 和 doc_id 列表
        recalled_chunk_ids = [h.get("chunk_id") for h in hits if h.get("chunk_id")]
        recalled_doc_ids = [h.get("item_id") for h in hits if h.get("item_id")]

        # 使用 chunk_ids 计算指标（主要评估对象是 chunk 级别）
        expected_for_metrics = expected_chunk_ids if expected_chunk_ids else expected_doc_ids
        predicted_for_metrics = recalled_chunk_ids if expected_chunk_ids else recalled_doc_ids

        # 逐指标
        metrics: dict[str, Any] = {
            "case_id": case_id,
            "recalled_count": len(hits),
            "latency_ms": latency_ms,
            "predicted_ids": predicted_for_metrics,
            "expected_ids": expected_for_metrics,
            "recalled_doc_ids": recalled_doc_ids,
            "recalled_chunk_ids": recalled_chunk_ids,
            "hits": [
                {
                    "chunk_id": h.get("chunk_id"),
                    "item_id": h.get("item_id"),
                    "score": h.get("score", 0.0),
                    "recall_sources": h.get("recall_sources", []),
                }
                for h in hits[:top_k]
            ],
        }

        for k in _DEFAULT_K_VALUES:
            metrics[f"recall@{k}"] = recall_at_k(predicted_for_metrics, expected_for_metrics, k)
            metrics[f"ndcg@{k}"] = ndcg_at_k(predicted_for_metrics, expected_for_metrics, k)
        metrics["mrr"] = mrr(predicted_for_metrics, expected_for_metrics)

        return metrics

    # ------------------------------------------------------------------
    #  回调方法
    # ------------------------------------------------------------------

    async def _callback_completed(
        self,
        task_code: str,
        total_cases: int,
        completed_cases: int,
        metric_summary: dict,
        case_results: list[dict],
    ) -> dict:
        """向 Java 回调评测完成结果。"""
        body = {
            "taskCode": task_code,
            "taskStatus": "completed",
            "totalCases": total_cases,
            "completedCases": completed_cases,
            "metricSummary": json.dumps(metric_summary, ensure_ascii=False),
            "caseResults": [
                self._to_callback_case_result(r, metric_summary) for r in case_results
            ],
        }
        return await self._post_callback(body, task_code)

    async def _callback_failed(self, task_code: str, error_message: str) -> dict:
        """向 Java 回调评测失败结果。"""
        body = {
            "taskCode": task_code,
            "taskStatus": "failed",
            "totalCases": 0,
            "completedCases": 0,
            "errorMessage": error_message,
            "caseResults": [],
        }
        return await self._post_callback(body, task_code)

    async def _post_callback(self, body: dict, task_code: str) -> dict:
        """POST 回调到 Java /internal/rag/eval/callback，带重试和 GW 鉴权。"""
        callback_url = f"{self._base_url}/internal/rag/eval/callback"
        callback_id = uuid.uuid4().hex
        body = dict(body)
        body["callbackId"] = callback_id
        last_error: str | None = None
        for attempt in range(1, self._max_retries + 1):
            try:
                headers = self._build_headers()
                resp = await self._client.post(callback_url, json=body, headers=headers)
                resp.raise_for_status()
                response_payload = resp.json() if resp.content else {}
                logger.info(
                    "【评测回调】成功 | task_code=%s | status=%s | 第%d次尝试",
                    task_code, body.get("taskStatus"), attempt,
                )
                return {
                    "callbackId": callback_id,
                    "callbackUrl": callback_url,
                    "callbackDelivered": True,
                    "callbackResponse": response_payload,
                }
            except Exception as exc:
                last_error = str(exc)[:200]
                logger.warning(
                    "【评测回调】失败 | task_code=%s | 第%d/%d次 | 错误=%s",
                    task_code, attempt, self._max_retries, last_error,
                )
                if isinstance(exc, httpx.HTTPStatusError) and 400 <= exc.response.status_code < 500:
                    logger.error(
                        "【评测回调】协议/鉴权错误，不再重试 | task_code=%s | status_code=%d",
                        task_code, exc.response.status_code,
                    )
                    break

        logger.error("【评测回调】重试耗尽 | task_code=%s", task_code)
        return {
            "callbackId": callback_id,
            "callbackUrl": callback_url,
            "callbackDelivered": False,
            "callbackError": last_error,
        }

    # ------------------------------------------------------------------
    #  内部工具
    # ------------------------------------------------------------------

    def _build_headers(self) -> dict:
        """构建回调请求头；未配置跨系统凭证时不加签名头（与 JavaGateway 行为一致）。"""
        headers = {"Content-Type": "application/json"}
        if self._gw_sys_id and self._gw_access_key_secret:
            headers["sysid"] = self._gw_sys_id
            headers["sign-server-auth"] = _build_gw_auth_token(
                self._gw_sys_id, self._gw_access_key_secret
            )
        return headers

    @staticmethod
    def _parse_eval_config(eval_config: Any) -> dict:
        """解析 eval_config，支持 JSON 字符串或已解析的 dict。"""
        if eval_config is None:
            return {}
        if isinstance(eval_config, dict):
            return eval_config
        if isinstance(eval_config, str):
            try:
                return json.loads(eval_config)
            except json.JSONDecodeError:
                logger.warning("【评测执行】eval_config JSON 解析失败: %.100s", eval_config)
                return {}
        return {}

    @staticmethod
    def _parse_json_list(raw: Any) -> list[str]:
        """解析 JSON 数组字符串为 Python list。"""
        if raw is None:
            return []
        if isinstance(raw, list):
            return [str(x) for x in raw]
        if isinstance(raw, str):
            try:
                parsed = json.loads(raw)
                if isinstance(parsed, list):
                    return [str(x) for x in parsed]
            except json.JSONDecodeError:
                pass
        return []

    @staticmethod
    def _to_callback_case_result(case_result: dict, metric_summary: dict) -> dict:
        """将逐用例评测结果转换为 Java EvalCaseResultDto 格式。"""
        k_values = _DEFAULT_K_VALUES
        recall_at_k_map = {}
        ndcg_at_k_map = {}
        for k in k_values:
            rk = case_result.get(f"recall@{k}")
            nk = case_result.get(f"ndcg@{k}")
            if rk is not None:
                recall_at_k_map[str(k)] = round(rk, 6)
            if nk is not None:
                ndcg_at_k_map[str(k)] = round(nk, 6)

        return {
            "caseId": case_result.get("case_id"),
            "rank": case_result.get("rank"),
            "score": case_result.get("score"),
            "recallAtK": json.dumps(recall_at_k_map, ensure_ascii=False),
            "mrr": case_result.get("mrr"),
            "ndcgAtK": json.dumps(ndcg_at_k_map, ensure_ascii=False),
            "recalledDocIds": json.dumps(
                case_result.get("recalled_doc_ids", []), ensure_ascii=False
            ),
            "recalledChunkIds": json.dumps(
                case_result.get("recalled_chunk_ids", []), ensure_ascii=False
            ),
            "latencyMs": case_result.get("latency_ms"),
            "errorMessage": case_result.get("error_message"),
            "answerText": case_result.get("answer_text"),
            "citations": json.dumps(case_result.get("citations", []), ensure_ascii=False),
            "tokenCount": case_result.get("token_count"),
            "cost": case_result.get("cost"),
            "failureType": case_result.get("failure_type"),
            "answerMetricsJson": case_result.get("answer_metrics_json"),
        }
