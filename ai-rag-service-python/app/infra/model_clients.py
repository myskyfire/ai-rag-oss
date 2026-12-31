"""
外部模型客户端（Embedding / Rerank / LLM / MultimodalEmbedding）。

设计依据：
- RAG外部模型接入与参数策略设计文档.md — 模型接入方式与参数
- RAG参数中心与实验配置平台设计文档.md — 模型配置管理
"""

import base64
import logging
import time

import httpx

from app.infra.observability import get_observability
from app.infra.model_rate_limiter import get_model_rate_limiter


logger = logging.getLogger(__name__)


def _limit_from_config(cfg: dict | None, prefix: str) -> tuple[int | None, int | None]:
    """从模型配置提取每模型限流值，返回 (max_concurrency, qps)；缺省返回 (None, None) 回退全局。

    embedding/rerank/llm 三类各自用不同前缀（embedding_/reranker_/llm_），
    避免一个模型的限额误用到另一个模型。
    """
    cfg = cfg or {}
    def _pick(key: str) -> int | None:
        if key not in cfg or cfg[key] is None:
            return None
        try:
            return max(0, int(cfg[key]))
        except (ValueError, TypeError):
            return None
    return _pick(f"{prefix}max_concurrency"), _pick(f"{prefix}qps")


# OpenAI 兼容服务的各能力端点。用户只需把 api_url 配到 base（如 .../v1），
# 由本函数按模型类型补齐具体端点；已配全的保持原样，兼容历史配置。
_ENDPOINT_BY_KIND = {
    "embeddings": "/embeddings",
    "rerank": "/rerank",
    "chat": "/chat/completions",
}
_ALL_ENDPOINTS = tuple(_ENDPOINT_BY_KIND.values())


def ensure_model_endpoint(api_url: str | None, kind: str) -> str | None:
    """把模型 base URL 规范成具体能力端点，兼容「只配到 /v1」与「已配全端点」两种写法。

    - 空值原样返回（调用方有未配置降级逻辑）；
    - 已以任一 OpenAI 兼容端点结尾（/embeddings、/rerank、/chat/completions）→ 原样返回，
      不重复拼接；
    - 否则按 ``kind`` 补上对应端点：embeddings / rerank / chat。

    例：{@code https://host/v1} + kind=embeddings -> {@code https://host/v1/embeddings}；
    {@code https://host/v1/embeddings} + kind=embeddings -> 原样。
    """
    if not api_url:
        return api_url
    url = api_url.strip()
    if not url:
        return api_url
    while url.endswith("/") and not url.endswith("://"):
        url = url[:-1]
    lower = url.lower()
    if any(lower.endswith(ep) for ep in _ALL_ENDPOINTS):
        return url
    suffix = _ENDPOINT_BY_KIND.get(kind)
    if not suffix:
        return url
    return url + suffix


def _is_zero_vector(vec: list[float]) -> bool:
    """判断单个向量是否为零向量（所有维度均为 0.0）。"""
    return all(v == 0.0 for v in vec)


def _warn_zero_vectors(embeddings: list[list[float]], label: str, trace_id: str | None = None) -> None:
    """如果存在零向量，输出告警日志。"""
    if not embeddings:
        return
    zero_count = sum(1 for e in embeddings if _is_zero_vector(e))
    if zero_count > 0:
        total = len(embeddings)
        logger.warning(
            "【Embedding】零向量降级告警 | %s | 零向量数=%d/%d (%.1f%%) | 请检查 embedding 服务是否正常",
            label, zero_count, total, zero_count * 100.0 / total,
            extra={"trace_id": trace_id},
        )


class EmbeddingClient:
    def __init__(
        self,
        api_url: str,
        model: str,
        batch_size: int,
        timeout_ms: int,
        api_key: str | None = None,
        default_dim: int = 1024,
    ) -> None:
        self.api_url = api_url
        self.model = model
        self.batch_size = batch_size
        self.timeout_ms = timeout_ms
        self.api_key = api_key
        self.default_dim = default_dim
        # 构造值仅作动态配置未启用/读取失败时的默认兜底；每次 embed 会读取页面动态配置 embedding.batch-size（1~256）
        self.batch_size = max(1, min(int(batch_size or 16), 256))
        # 首次真实调用后自动检测模型实际维度
        self._detected_dim: int | None = None
        # 共享 httpx 连接池，复用 TCP/TLS 连接，避免每次请求重新握手
        self._client = httpx.AsyncClient(
            timeout=timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )
        logger.info(
            "【Embedding】客户端初始化 | url=%s | model=%s | batch=%d | timeout=%dms | default_dim=%d",
            api_url, model, batch_size, timeout_ms, default_dim,
        )

    async def close(self) -> None:
        """关闭共享连接池。"""
        await self._client.aclose()

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        await self.close()

    @property
    def detected_dim(self) -> int | None:
        return self._detected_dim

    def _fallback_dim(self) -> int:
        return self._detected_dim or self.default_dim or 1024

    async def embed(self, texts: list[str], knowledge_base_config: dict | None = None, trace_id: str | None = None) -> list[list[float]]:
        kb_cfg = knowledge_base_config or {}
        active_model = kb_cfg.get("embedding_model") or self.model
        # Embedding 端点/密钥只来自运行时配置（Java 从 kb_model 解析下发），回退构造值（默认空/占位，不再读配置文件）。
        active_api_url = kb_cfg.get("embedding_api_url") or self.api_url
        # 零向量降级维度（仅用于空文本或异常批次占位）：优先取知识库配置的 embedding_dimension，其次自动检测/默认维度
        cfg_dim = kb_cfg.get("embedding_dimension")

        def _zero_dim() -> int:
            return int(cfg_dim) if cfg_dim else self._fallback_dim()

        if not texts:
            return []

        if not active_model or str(active_model).startswith("placeholder-"):
            raise ValueError(
                "未配置 Embedding 模型：请先在「系统管理 → 模型管理」注册并启用 Embedding 模型，"
                "再在知识库配置页选择 Embedding 模型后重试"
            )
        if not active_api_url:
            raise ValueError(
                f"Embedding 模型 {active_model} 未配置 API 地址（apiUrl），请到模型管理页补齐后重试"
            )

        # 过滤空字符串/空白字符串，API 不允许空输入；保留索引以便回到原位
        non_empty_indices: list[int] = []
        filtered_texts: list[str] = []
        for idx, t in enumerate(texts):
            stripped = t.strip() if t else ""
            if stripped:
                non_empty_indices.append(idx)
                filtered_texts.append(stripped)

        if not filtered_texts:
            logger.warning("【Embedding】所有文本均为空，使用零向量 | 文本数=%d", len(texts),
                            extra={"trace_id": trace_id})
            result = [[0.0] * _zero_dim() for _ in texts]
            _warn_zero_vectors(result, "所有文本为空", trace_id)
            return result

        # 批大小走页面动态配置 embedding.batch-size（1~256），每次调用读取，改完无需重启
        from app.core.runtime_config import resolve_embedding_batch_size

        batch_size = await resolve_embedding_batch_size(self.batch_size)
        filtered_embeddings: list[list[float]] = []
        api_key = kb_cfg.get("embedding_api_key") or self.api_key

        obs = get_observability()
        embed_span = obs.start("gen_ai.embeddings", "CLIENT", trace_id)
        embed_span.attr("gen_ai.operation.name", "embeddings") \
            .attr("gen_ai.request.model", active_model) \
            .attr("rag.embedding.text_count", len(filtered_texts))

        total_batches = (len(filtered_texts) + batch_size - 1) // batch_size
        for i in range(0, len(filtered_texts), batch_size):
            batch = filtered_texts[i : i + batch_size]
            batch_no = i // batch_size + 1
            logger.info(
                "【Embedding】发送请求 | trace_id=%s | 批次=%d/%d | 文本数=%d | model=%s",
                trace_id, batch_no, total_batches, len(batch), active_model,
            )
            try:
                headers = {"Content-Type": "application/json"}
                if api_key:
                    headers["Authorization"] = f"Bearer {api_key}"
                # 跨副本模型限流：每模型限额（ext_config）优先，回退全局动态配置
                max_cc, qps = _limit_from_config(knowledge_base_config, "embedding_")
                async with get_model_rate_limiter().guard("embedding", active_model, max_cc, qps):
                    response = await self._client.post(
                        ensure_model_endpoint(active_api_url, "embeddings"),
                        json={
                            "model": active_model,
                            "input": batch,
                        },
                        headers=headers,
                    )
                if response.status_code != 200:
                    error_body = response.text[:500]
                    logger.error(
                        "【Embedding】API 返回非200 | 批次=%d/%d | status=%d | body=%s",
                        batch_no, total_batches, response.status_code, error_body,
                    )
                    raise ValueError(f"Embedding API returned {response.status_code}: {error_body}")
                payload = response.json()

                data = payload.get("data")
                if isinstance(data, list):
                    batch_embeddings = [
                        item.get("embedding", [0.0] * _zero_dim())
                        for item in data
                    ]
                elif isinstance(payload, list):
                    batch_embeddings = payload
                else:
                    raise ValueError(f"Unexpected embedding response format: {list(payload.keys())[:5]}")

                # 首次成功：自动检测并记录模型实际维度
                if batch_embeddings and batch_embeddings[0]:
                    actual_dim = len(batch_embeddings[0])
                    if self._detected_dim is None:
                        self._detected_dim = actual_dim
                        logger.info(
                            "【Embedding】自动检测维度 | model=%s | dim=%d",
                            active_model, actual_dim,
                        )
                    elif self._detected_dim != actual_dim:
                        logger.warning(
                            "【Embedding】维度变化！model=%s | 旧=%d | 新=%d，更新为最新值",
                            active_model, self._detected_dim, actual_dim,
                        )
                        self._detected_dim = actual_dim

                filtered_embeddings.extend(batch_embeddings)
                logger.info(
                    "【Embedding】请求成功 | 批次=%d/%d | 返回向量数=%d | 维度=%d",
                    batch_no, total_batches, len(batch_embeddings),
                    len(batch_embeddings[0]) if batch_embeddings else 0,
                )
            except Exception:
                logger.exception(
                    "【Embedding】请求失败，该批次使用零向量 | 批次=%d/%d",
                    batch_no, total_batches,
                )
                filtered_embeddings.extend([[0.0] * _zero_dim() for _ in batch])

        # 将 filtered 结果映射回原始 texts 索引：空文本 → 零向量，非空文本 → 对应 embedding
        all_embeddings: list[list[float]] = []
        fi = 0
        for i in range(len(texts)):
            if non_empty_indices and fi < len(non_empty_indices) and non_empty_indices[fi] == i:
                all_embeddings.append(filtered_embeddings[fi] if fi < len(filtered_embeddings) else [0.0] * _zero_dim())
                fi += 1
            else:
                all_embeddings.append([0.0] * _zero_dim())

        logger.info(
            "【Embedding】全部完成 | 总文本数=%d | 有效文本=%d | 输出向量数=%d",
            len(texts), len(filtered_texts), len(all_embeddings),
        )
        embed_span.attr("rag.embedding.batch_count", total_batches) \
            .attr("rag.embedding.output_count", len(all_embeddings)) \
            .attr("rag.embedding.dimension", len(all_embeddings[0]) if all_embeddings else 0)
        obs.finish(embed_span)
        _warn_zero_vectors(all_embeddings, f"最终输出(trace_id={trace_id})", trace_id)
        return all_embeddings


class RerankClient:
    def __init__(self, api_url: str, model: str, top_n: int, timeout_ms: int, api_key: str | None = None) -> None:
        self.api_url = api_url
        self.model = model
        self.top_n = top_n
        self.timeout_ms = timeout_ms
        self.api_key = api_key
        self._client = httpx.AsyncClient(
            timeout=timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )
        logger.info(
            "【Rerank】客户端初始化 | url=%s | model=%s | top_n=%d | timeout=%dms",
            api_url, model, top_n, timeout_ms,
        )

    async def close(self) -> None:
        await self._client.aclose()

    async def rerank(self, query: str, candidates: list[dict], knowledge_base_config: dict | None = None) -> list[dict]:
        kb_cfg = knowledge_base_config or {}
        active_model = kb_cfg.get("reranker_model", self.model) or self.model
        api_key = kb_cfg.get("reranker_api_key") or self.api_key
        # 端点优先取运行时配置（Java 从 kb_model 下发），回退构造值。
        active_api_url = kb_cfg.get("reranker_api_url") or self.api_url
        # KB 配置可能是占位值，回退到真实模型
        if not active_model or active_model.startswith("placeholder-"):
            active_model = self.model
        if not active_api_url or active_model.startswith("placeholder-"):
            logger.info("【Rerank】未配置模型，按原始分数降序返回 | 候选数=%d", len(candidates))
            fallback = sorted(candidates, key=lambda c: c.get("score", 0.0), reverse=True)[: self.top_n]
            for item in fallback:
                item.setdefault("rerank_degraded", True)
            return fallback
        logger.info(
            "【Rerank】发送请求 | model=%s | 候选数=%d | query=%.60s",
            active_model, len(candidates), query[:60],
        )
        obs = get_observability()
        rank_span = obs.start("rag.rerank", "CLIENT")
        rank_span.attr("gen_ai.request.model", active_model) \
            .attr("rag.rerank.candidate_count", len(candidates))
        try:
            headers = {"Content-Type": "application/json"}
            if api_key:
                headers["Authorization"] = f"Bearer {api_key}"
            # 跨副本模型限流：每模型限额优先，回退全局动态配置
            max_cc, qps = _limit_from_config(kb_cfg, "reranker_")
            async with get_model_rate_limiter().guard("rerank", active_model, max_cc, qps):
                response = await self._client.post(
                    ensure_model_endpoint(active_api_url, "rerank"),
                    json={
                        "model": active_model,
                        "query": query,
                        "documents": [c.get("snippet") or c.get("chunk_text") or c.get("text", "") for c in candidates],
                    },
                    headers=headers,
                )
            response.raise_for_status()
            payload = response.json()
            # 兼容两种格式：results (带 relevance_score) 或 candidates
            if "results" in payload:
                # OpenAI/Jina 兼容格式: {"results": [{"index": 0, "relevance_score": 0.9}, ...]}
                indexed = sorted(payload["results"], key=lambda r: r.get("index", 0))
                for i, result in enumerate(indexed):
                    if i < len(candidates):
                        candidates[i]["score"] = result.get("relevance_score", candidates[i].get("score", 0))
                reranked = sorted(candidates, key=lambda c: c.get("score", 0.0), reverse=True)[: self.top_n]
            else:
                reranked = payload.get("candidates", candidates)
            logger.info("【Rerank】完成 | 输出数=%d", len(reranked[: self.top_n]))
            rank_span.attr("rag.rerank.output_count", len(reranked[: self.top_n]))
            obs.finish(rank_span)
            return reranked[: self.top_n]
        except Exception as exc:
            rank_span.attr("rag.rerank.degraded", True)
            obs.fail(rank_span, type(exc).__name__)
            logger.exception("【Rerank】请求失败，降级为原始分数排序 | 候选数=%d", len(candidates))
            fallback = sorted(candidates, key=lambda c: c.get("score", 0.0), reverse=True)[: self.top_n]
            for item in fallback:
                item.setdefault("rerank_degraded", True)
            return fallback


class LLMClient:
    def __init__(self, api_url: str, model: str, timeout_ms: int, max_tokens: int,
                 api_key: str | None = None) -> None:
        self.api_url = api_url
        self.model = model
        self.timeout_ms = timeout_ms
        self.max_tokens = max_tokens
        self.api_key = api_key
        self._client = httpx.AsyncClient(
            timeout=timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )
        logger.info(
            "【LLM】客户端初始化 | url=%s | model=%s | timeout=%dms | max_tokens=%d",
            api_url, model, timeout_ms, max_tokens,
        )

    async def close(self) -> None:
        await self._client.aclose()

    async def generate(self, prompt: str, knowledge_base_config: dict | None = None,
                       trace_id: str | None = None, timeout_seconds: float | None = None) -> dict:
        """调用 LLM 生成。timeout_seconds 为可选的按请求短超时（如问题生成旁路用 20s），
        不传时沿用客户端构造时的 timeout。"""
        kb_config = knowledge_base_config or {}
        active_model = kb_config.get("llm_model", self.model)
        active_api_url = kb_config.get("llm_api_url") or self.api_url
        active_api_key = kb_config.get("llm_api_key") or self.api_key or None
        active_max_tokens = kb_config.get("llm_max_tokens") or self.max_tokens
        # 从 ext_config 中提取 temperature / top_p 等额外参数
        ext_config = kb_config.get("llm_ext_config") or {}

        # 占位模型/未配置 → 向后兼容：返回占位回答
        if not active_model or active_model.startswith("placeholder-") or not active_api_url or active_api_url.startswith("http://placeholder"):
            logger.info(
                "【LLM】未配置有效模型，返回占位回答 | model=%s | api_url=%s",
                active_model, active_api_url,
            )
            return {"answer": "placeholder response", "prompt": prompt}

        logger.info(
            "【LLM】生成请求 | model=%s | api_url=%s | prompt长度=%d | max_tokens=%d",
            active_model, active_api_url, len(prompt), active_max_tokens,
        )
        obs = get_observability()
        span = obs.start("gen_ai.chat", "CLIENT", trace_id)
        span.attr("gen_ai.system", "openai").attr("gen_ai.operation.name", "chat") \
            .attr("gen_ai.request.model", active_model) \
            .attr("gen_ai.request.prompt_length", len(prompt))
        if obs.capture_content:
            span.attr("gen_ai.prompt", prompt[:2000])
        started = time.perf_counter()
        try:
            headers = {"Content-Type": "application/json"}
            if active_api_key:
                headers["Authorization"] = f"Bearer {active_api_key}"
            payload = {
                "model": active_model,
                "messages": [
                    {"role": "user", "content": prompt},
                ],
                "max_tokens": active_max_tokens,
            }
            # 合并 ext_config 中的额外参数（如 temperature, top_p 等）
            if isinstance(ext_config, dict) and ext_config:
                payload.update(ext_config)
            # think 模式开关（v2.1）：仅当调用方显式传入 enable_thinking 时下发，
            # 避免破坏未配置 think 的模型/测试。富化场景默认 false 由 worker 层按 KB 配置决定。
            if "enable_thinking" in kb_config:
                payload["enable_thinking"] = bool(kb_config["enable_thinking"])
            request_kwargs = {"json": payload, "headers": headers}
            if timeout_seconds is not None and timeout_seconds > 0:
                request_kwargs["timeout"] = timeout_seconds
            # 跨副本模型限流：每模型限额优先，回退全局动态配置
            max_cc, qps = _limit_from_config(kb_config, "llm_")
            async with get_model_rate_limiter().guard("llm", active_model, max_cc, qps):
                response = await self._client.post(
                    ensure_model_endpoint(active_api_url, "chat"),
                    **request_kwargs,
                )
            if response.status_code != 200:
                error_body = response.text[:500]
                logger.error(
                    "【LLM】API 返回非200 | status=%d | body=%s",
                    response.status_code, error_body,
                )
                raise ValueError(f"LLM API returned {response.status_code}: {error_body}")
            payload_resp = response.json()
            # 兼容 OpenAI Chat Completions 格式
            choices = payload_resp.get("choices")
            if choices and len(choices) > 0:
                message = choices[0].get("message") or {}
                answer = message.get("content", "")
            else:
                # 回退到纯 text 格式
                answer = payload_resp.get("content") or payload_resp.get("text") or ""
            logger.info(
                "【LLM】生成完成 | model=%s | 回答长度=%d",
                active_model, len(answer),
            )
            usage = payload_resp.get("usage") or {}
            if usage:
                span.attr("gen_ai.usage.input_tokens", usage.get("prompt_tokens", 0)) \
                    .attr("gen_ai.usage.output_tokens", usage.get("completion_tokens", 0))
            span.attr("gen_ai.response.model", active_model).attr("gen_ai.response.length", len(answer))
            if obs.capture_content:
                span.attr("gen_ai.completion", answer[:2000])
            obs.finish(span)
            return {"answer": answer, "prompt": prompt}
        except Exception as exc:
            span.attr("gen_ai.request.duration_ms", int((time.perf_counter() - started) * 1000))
            obs.fail(span, type(exc).__name__)
            logger.exception("【LLM】请求失败，返回空回答")
            return {"answer": "", "prompt": prompt}


class MultimodalEmbeddingClient:
    """多模态 Embedding 客户端（qwen3-vl-embedding 等模型）。

    通过 Chat Completions API 将文本和图片映射到同一向量空间，
    实现跨模态检索（文本查询可直接检索图片分片）。
    """

    def __init__(
        self,
        api_url: str,
        model: str,
        timeout_ms: int,
        api_key: str | None = None,
        default_dim: int = 1024,
    ) -> None:
        self.api_url = api_url
        self.model = model
        self.timeout_ms = timeout_ms
        self.api_key = api_key
        self.default_dim = default_dim
        self._detected_dim: int | None = None
        self._client = httpx.AsyncClient(
            timeout=timeout_ms / 1000,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )
        logger.info(
            "【MultimodalEmbedding】客户端初始化 | url=%s | model=%s | timeout=%dms | default_dim=%d",
            api_url, model, timeout_ms, default_dim,
        )

    async def close(self) -> None:
        await self._client.aclose()

    @property
    def detected_dim(self) -> int | None:
        return self._detected_dim

    def _fallback_dim(self) -> int:
        return self._detected_dim or self.default_dim or 1024

    async def embed_texts(
        self,
        texts: list[str],
        knowledge_base_config: dict | None = None,
        trace_id: str | None = None,
    ) -> list[list[float]]:
        """将纯文本通过 Chat Completions API 嵌入到多模态向量空间。

        文本与图片使用同一模型、同一向量空间，因此文本查询可直接检索图片分片。
        """
        if not texts:
            return []

        active_model = (knowledge_base_config or {}).get("multimodal_embedding_model", self.model)
        api_key = (knowledge_base_config or {}).get("multimodal_embedding_api_key") or self.api_key
        api_url = (knowledge_base_config or {}).get("multimodal_embedding_api_url") or self.api_url

        # 过滤空字符串
        non_empty_indices: list[int] = []
        filtered_texts: list[str] = []
        for idx, t in enumerate(texts):
            stripped = t.strip() if t else ""
            if stripped:
                non_empty_indices.append(idx)
                filtered_texts.append(stripped)

        if not filtered_texts:
            logger.warning(
                "【MultimodalEmbedding】所有文本均为空，使用零向量 | 文本数=%d",
                len(texts), extra={"trace_id": trace_id},
            )
            result = [[0.0] * self._fallback_dim() for _ in texts]
            _warn_zero_vectors(result, "所有文本为空(多模态)", trace_id)
            return result

        if not api_url or active_model.startswith("placeholder-"):
            logger.info(
                "【MultimodalEmbedding】未配置模型，使用零向量占位 | model=%s | 文本数=%d",
                active_model, len(texts),
                extra={"trace_id": trace_id},
            )
            result = [[0.0] * self._fallback_dim() for _ in texts]
            _warn_zero_vectors(result, f"未配置模型(model={active_model}, multimodal)", trace_id)
            return result

        filtered_embeddings: list[list[float]] = []
        total = len(filtered_texts)
        for i, text in enumerate(filtered_texts):
            batch_no = i + 1
            logger.info(
                "【MultimodalEmbedding】文本嵌入请求 | trace_id=%s | %d/%d | len=%d | model=%s",
                trace_id, batch_no, total, len(text), active_model,
            )
            try:
                headers = {"Content-Type": "application/json"}
                if api_key:
                    headers["Authorization"] = f"Bearer {api_key}"
                async with get_model_rate_limiter().guard("embedding", active_model):
                    response = await self._client.post(
                        ensure_model_endpoint(api_url, "chat"),
                        json={
                            "model": active_model,
                            "messages": [{"role": "user", "content": text}],
                        },
                        headers=headers,
                    )
                if response.status_code != 200:
                    error_body = response.text[:500]
                    logger.error(
                        "【MultimodalEmbedding】API 返回非200 | %d/%d | status=%d | body=%s",
                        batch_no, total, response.status_code, error_body,
                    )
                    raise ValueError(
                        f"MultimodalEmbedding API returned {response.status_code}: {error_body}"
                    )
                embedding = self._extract_embedding(response.json(), text[:80])
                filtered_embeddings.append(embedding)
                # 首次成功：自动检测维度
                if embedding and self._detected_dim is None:
                    self._detected_dim = len(embedding)
                    logger.info(
                        "【MultimodalEmbedding】自动检测维度 | model=%s | dim=%d",
                        active_model, len(embedding),
                    )
                logger.info(
                    "【MultimodalEmbedding】文本嵌入成功 | %d/%d | dim=%d",
                    batch_no, total, len(embedding),
                )
            except Exception:
                logger.exception(
                    "【MultimodalEmbedding】文本嵌入失败，使用零向量 | %d/%d",
                    batch_no, total,
                )
                filtered_embeddings.append([0.0] * self._fallback_dim())

        # 将 filtered 结果映射回原始 texts 索引
        all_embeddings: list[list[float]] = []
        fi = 0
        for i in range(len(texts)):
            if non_empty_indices and fi < len(non_empty_indices) and non_empty_indices[fi] == i:
                all_embeddings.append(
                    filtered_embeddings[fi]
                    if fi < len(filtered_embeddings)
                    else [0.0] * self._fallback_dim()
                )
                fi += 1
            else:
                all_embeddings.append([0.0] * self._fallback_dim())

        logger.info(
            "【MultimodalEmbedding】文本嵌入全部完成 | 总文本数=%d | 有效=%d | 输出=%d",
            len(texts), len(filtered_texts), len(all_embeddings),
        )
        _warn_zero_vectors(all_embeddings, f"最终输出(multimodal, trace_id={trace_id})", trace_id)
        return all_embeddings

    async def embed_images(
        self,
        images: list[bytes],
        knowledge_base_config: dict | None = None,
        trace_id: str | None = None,
    ) -> list[list[float]]:
        """将图片通过 Chat Completions Vision API 嵌入到多模态向量空间。

        使用 base64 data URL 格式发送图片，与 embed_texts 共享同一向量空间。
        """
        if not images:
            return []

        active_model = (knowledge_base_config or {}).get("multimodal_embedding_model", self.model)
        api_key = (knowledge_base_config or {}).get("multimodal_embedding_api_key") or self.api_key
        api_url = (knowledge_base_config or {}).get("multimodal_embedding_api_url") or self.api_url

        if not api_url or active_model.startswith("placeholder-"):
            logger.info(
                "【MultimodalEmbedding】未配置模型，使用零向量占位 | model=%s | 图片数=%d",
                active_model, len(images),
                extra={"trace_id": trace_id},
            )
            result = [[0.0] * self._fallback_dim() for _ in images]
            _warn_zero_vectors(result, f"未配置模型(model={active_model}, multimodal images)", trace_id)
            return result

        embeddings: list[list[float]] = []
        total = len(images)
        for i, img_bytes in enumerate(images):
            batch_no = i + 1
            logger.info(
                "【MultimodalEmbedding】图片嵌入请求 | trace_id=%s | %d/%d | size=%d bytes | model=%s",
                trace_id, batch_no, total, len(img_bytes), active_model,
            )
            try:
                # 编码为 base64 data URL
                b64 = base64.b64encode(img_bytes).decode("utf-8")
                # 根据 magic bytes 推断 MIME 类型
                mime = self._guess_mime(img_bytes)
                data_url = f"data:{mime};base64,{b64}"

                headers = {"Content-Type": "application/json"}
                if api_key:
                    headers["Authorization"] = f"Bearer {api_key}"
                async with get_model_rate_limiter().guard("embedding", active_model):
                    response = await self._client.post(
                        ensure_model_endpoint(api_url, "chat"),
                        json={
                            "model": active_model,
                            "messages": [
                                {
                                    "role": "user",
                                    "content": [
                                        {
                                            "type": "image_url",
                                            "image_url": {"url": data_url},
                                        }
                                    ],
                                }
                            ],
                        },
                        headers=headers,
                    )
                if response.status_code != 200:
                    error_body = response.text[:500]
                    logger.error(
                        "【MultimodalEmbedding】图片 API 返回非200 | %d/%d | status=%d | body=%s",
                        batch_no, total, response.status_code, error_body,
                    )
                    raise ValueError(
                        f"MultimodalEmbedding image API returned {response.status_code}: {error_body}"
                    )
                embedding = self._extract_embedding(response.json(), f"image[{batch_no}]")
                embeddings.append(embedding)
                if embedding and self._detected_dim is None:
                    self._detected_dim = len(embedding)
                    logger.info(
                        "【MultimodalEmbedding】自动检测维度 | model=%s | dim=%d",
                        active_model, len(embedding),
                    )
                logger.info(
                    "【MultimodalEmbedding】图片嵌入成功 | %d/%d | dim=%d",
                    batch_no, total, len(embedding),
                )
            except Exception:
                logger.exception(
                    "【MultimodalEmbedding】图片嵌入失败，使用零向量 | %d/%d",
                    batch_no, total,
                )
                embeddings.append([0.0] * self._fallback_dim())

        logger.info(
            "【MultimodalEmbedding】图片嵌入全部完成 | 总数=%d | 输出=%d",
            len(images), len(embeddings),
        )
        _warn_zero_vectors(embeddings, f"最终输出(multimodal images, trace_id={trace_id})", trace_id)
        return embeddings

    @staticmethod
    def _guess_mime(img_bytes: bytes) -> str:
        """通过 magic bytes 推断图片 MIME 类型。"""
        if img_bytes[:4] == b"\x89PNG":
            return "image/png"
        if img_bytes[:2] == b"\xff\xd8":
            return "image/jpeg"
        if img_bytes[:4] in (b"MM\x00\x2a", b"II\x2a\x00"):
            return "image/tiff"
        if img_bytes[:2] == b"BM":
            return "image/bmp"
        return "image/png"  # 默认

    @staticmethod
    def _extract_embedding(response_json: dict, label: str = "") -> list[float]:
        """从 Chat Completions API 响应中提取 embedding 向量。

        兼容多种响应格式：
        - choices[0].message.content (字符串形式的 embedding 列表)
        - choices[0].embedding
        - data[0].embedding (兼容 /v1/embeddings 格式)
        - 顶层 embedding/last_hidden_state 字段
        """
        # 兼容 Chat Completions 响应
        choices = response_json.get("choices")
        if choices and len(choices) > 0:
            message = choices[0].get("message") or {}
            content = message.get("content", "")
            # qwen3-vl-embedding 可能直接在 content 中返回 embedding
            if isinstance(content, list) and content and isinstance(content[0], (int, float)):
                return [float(x) for x in content]
            if isinstance(content, str) and content:
                # 尝试解析为 JSON 数组
                import json as _json
                try:
                    parsed = _json.loads(content)
                    if isinstance(parsed, list) and parsed and isinstance(parsed[0], (int, float)):
                        return [float(x) for x in parsed]
                except (_json.JSONDecodeError, TypeError):
                    pass
            # 尝试 message 中的 embedding 字段
            embedding = message.get("embedding")
            if isinstance(embedding, list) and embedding:
                return [float(x) for x in embedding]

        # 兼容 /v1/embeddings 格式
        data = response_json.get("data")
        if isinstance(data, list) and len(data) > 0:
            embedding = data[0].get("embedding", [])
            if embedding:
                return [float(x) for x in embedding]

        # 兼容顶层字段
        for key in ("embedding", "last_hidden_state", "hidden_states"):
            val = response_json.get(key)
            if isinstance(val, list) and val and isinstance(val[0], (int, float)):
                return [float(x) for x in val]

        logger.warning(
            "【MultimodalEmbedding】无法从响应中提取 embedding | label=%s | keys=%s",
            label, list(response_json.keys())[:10],
        )
        raise ValueError(f"Cannot extract embedding from response for {label}")
