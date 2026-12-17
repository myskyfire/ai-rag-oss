"""L3 影子模式：上传文档相似度预检。

设计要点：
- 用途：上传预审阶段，用待入库文档文本查同 KB 已有向量，报告高相似文档，
  供上传者/审批人参考。**只报告、不拦截、不写库**。
- 影子模式：默认阈值高（0.92）、top_k 小（3）；Java 侧默认关闭，本接口即使被调用
  也不改变任何状态。是否转成 finding / 是否阻断完全由 Java 控制平面决定。
- 运行时模型配置：Embedding 端点/密钥从 Java 的 embedding_config 注入（kb_model 单源），
  配置文件不再提供模型端点；未注入时用 settings 默认（仅本地/兼容用途）。
"""

import logging

from app.core.config import load_settings
from app.infra.model_clients import EmbeddingClient
from app.infra.storage import QdrantClient

logger = logging.getLogger(__name__)


class SimilarityCheckWorker:
    """文档相似度影子比对（无状态业务，组件模块级复用）。"""

    _embedding: EmbeddingClient | None = None
    _qdrant: QdrantClient | None = None

    @classmethod
    def _ensure_components(cls) -> None:
        if cls._embedding is not None and cls._qdrant is not None:
            return
        settings = load_settings()
        ms = settings.model_services
        q = settings.qdrant
        cls._embedding = EmbeddingClient(
            api_url=ms.embedding_api_url,
            model=ms.embedding_model,
            batch_size=ms.embedding_batch_size,
            timeout_ms=ms.embedding_timeout_ms,
            api_key=ms.embedding_api_key,
        )
        cls._qdrant = QdrantClient(
            url=q.url,
            collection=q.chunk_collection,
            vector_size=q.vector_size,
            distance=q.distance,
            api_key=q.api_key,
            timeout_ms=q.timeout_ms,
            enabled=q.enabled,
        )

    async def check(
        self,
        text: str,
        kb_id: str,
        exclude_item_id: str | None,
        threshold: float,
        top_k: int,
        embedding_config: dict | None,
        trace_id: str | None = None,
    ) -> dict:
        """返回 {"matches":[...], "total":int, "degraded":bool, "reason":str}。"""
        result = {"matches": [], "total": 0, "degraded": False, "reason": ""}
        if not text or not text.strip():
            result["degraded"] = True
            result["reason"] = "empty_text"
            return result
        try:
            self._ensure_components()
            runtime_config = None
            if embedding_config:
                runtime_config = {
                    "embedding_model": embedding_config.get("model"),
                    "embedding_api_url": embedding_config.get("api_url"),
                    "embedding_api_key": embedding_config.get("api_key"),
                    "embedding_dimension": embedding_config.get("dimension"),
                }
                runtime_config = {k: v for k, v in runtime_config.items() if v is not None}
            vectors = await self._embedding.embed(
                [text[:4000]], knowledge_base_config=runtime_config, trace_id=trace_id)
            if not vectors or not vectors[0]:
                result["degraded"] = True
                result["reason"] = "embedding_empty"
                return result
            hits = await self._qdrant.search_chunks(
                vectors[0], [str(kb_id)], top_k=max(top_k * 3, 10))
            matches = []
            for h in hits:
                score = float(h.get("score") or 0.0)
                item_id = h.get("item_id")
                if score < threshold:
                    continue
                if exclude_item_id is not None and str(item_id) == str(exclude_item_id):
                    continue
                # 同一 item 的多个 chunk 只保留最高分，避免刷屏
                existing = next((m for m in matches if str(m["item_id"]) == str(item_id)), None)
                if existing:
                    if score > existing["score"]:
                        existing["score"] = score
                        existing["chunk_id"] = h.get("chunk_id")
                    continue
                matches.append({
                    "item_id": item_id,
                    "title": h.get("title"),
                    "chunk_id": h.get("chunk_id"),
                    "score": round(score, 4),
                })
            matches.sort(key=lambda m: m["score"], reverse=True)
            result["matches"] = matches[:top_k]
            result["total"] = len(matches)
            logger.info("【L3影子比对】完成 | kb_id=%s | matches=%d | trace_id=%s",
                        kb_id, result["total"], trace_id)
            return result
        except Exception as e:  # noqa: BLE001 - 影子模式必须 fail-soft，绝不阻断上传
            logger.warning("【L3影子比对】降级 | kb_id=%s | reason=%s | trace_id=%s",
                           kb_id, str(e)[:200], trace_id)
            result["degraded"] = True
            result["reason"] = str(e)[:200]
            return result
