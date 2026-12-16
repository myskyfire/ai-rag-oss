"""
候选文档重排序 Worker。

设计依据：
- RAG检索与问答链路详细设计文档.md — rerank 在检索链路中的位置
- RAG内部接口协议（Java↔Python）.md §4 — Java 调 Python rerank
"""

import logging

from app.core.config import load_settings
from app.infra.model_clients import RerankClient


logger = logging.getLogger(__name__)


class RerankWorker:
    def __init__(self) -> None:
        settings = load_settings()
        self._client = RerankClient(
            api_url=settings.model_services.rerank_api_url,
            model=settings.model_services.rerank_model,
            top_n=settings.model_services.rerank_top_n,
            timeout_ms=settings.model_services.rerank_timeout_ms,
            api_key=settings.model_services.rerank_api_key,
        )

    async def rerank(self, query: str, candidates: list[dict], knowledge_base_config: dict | None = None, trace_id: str | None = None) -> list[dict]:
        logger.info(
            "【重排序】Worker开始 | trace_id=%s | candidates=%d | query=%.60s",
            trace_id, len(candidates), query[:60] if query else "",
        )
        try:
            result = await self._client.rerank(query, candidates, knowledge_base_config=knowledge_base_config)
            logger.info(
                "【重排序】Worker完成 | trace_id=%s | 输入=%d | 输出=%d",
                trace_id, len(candidates), len(result),
            )
            return result
        except Exception as exc:
            logger.warning(
                "【重排序】模型不可用，降级为分数排序 | trace_id=%s | candidates=%d | reason=%s",
                trace_id, len(candidates), str(exc),
            )
            fallback = sorted(candidates, key=lambda item: item.get("score", 0), reverse=True)
            for item in fallback:
                item.setdefault("rerank_degraded", True)
            result = fallback[: self._client.top_n]
            logger.info(
                "【重排序】Worker降级完成 | trace_id=%s | 输入=%d | 输出=%d",
                trace_id, len(candidates), len(result),
            )
            return result
