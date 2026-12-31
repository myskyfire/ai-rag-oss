"""向量库写入侧抽象（协议 + 工厂）。

目的：把 Python 写入侧从"写死 QdrantClient"解耦为可替换后端。
- Qdrant（默认）：现有 QdrantClient，鸭子类型满足协议；
- Milvus：MilvusClient，基于 Milvus REST API v2，无新 SDK 依赖。

设计取舍：用 typing.Protocol 而非抽象基类，QdrantClient 无需继承即可满足，
避免改动既有类的继承链。工厂按 VECTOR_STORE_TYPE 创建，qdrant 为默认，
未识别值回退 qdrant 并告警，不因配置笔误导致服务起不来。
"""

from __future__ import annotations

import logging
from typing import Protocol, runtime_checkable

logger = logging.getLogger(__name__)


@runtime_checkable
class VectorStore(Protocol):
    """向量库写入/检索协议。所有后端实现必须提供这些方法（鸭子类型）。"""

    enabled: bool

    async def close(self) -> None: ...
    async def ensure_dimension(self, dim: int) -> bool: ...
    async def collection_exists(self, version_suffix: str) -> bool: ...
    async def delete_collection(self, version_suffix: str) -> bool: ...
    async def switch_version(self, version_suffix: str) -> bool: ...
    async def upsert_chunks(self, chunks: list[dict], version_suffix: str = "") -> int: ...
    async def delete_by_ids(self, chunk_ids: list[str]) -> int: ...
    async def delete_by_item_id(self, item_id: str, version_suffix: str = "") -> int: ...
    async def delete_orphan_points(self, batch_size: int = 256) -> int: ...
    async def count_points_by_item(self, item_id: str) -> int: ...
    async def list_chunk_ids_by_item(self, item_id: str) -> list[str] | None: ...
    async def set_effective_version(self, item_id: str, version_no: int) -> None: ...
    async def search_chunks(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 10,
        extra_filter: dict | None = None,
    ) -> list[dict]: ...
    async def upsert_entities(self, entities: list[dict]) -> int: ...
    async def search_entities(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 20,
    ) -> list[dict]: ...
    async def delete_entities_by_kb_id(self, kb_id: str) -> int: ...
    async def delete_entities_by_ids(self, entities: list[dict]) -> int: ...


def create_vector_store(settings) -> VectorStore:  # type: ignore[no-untyped-def]
    """按配置创建向量库客户端。qdrant 默认；milvus 为第二后端。

    从 settings.qdrant 复用通用参数（url/vector_size/distance/api_key 等），
    Milvus 额外读 settings.milvus；未配置 milvus 段时回退 qdrant 的 url 等基础项，
    便于最小配置起步。
    """
    store_type = str(getattr(settings, "vector_store_type", "qdrant") or "qdrant").strip().lower()
    if store_type == "milvus":
        from app.infra.milvus_client import MilvusClient

        milvus = getattr(settings, "milvus", None)
        if milvus is None:
            logger.warning("【向量库】请求 milvus 但未配置 milvus 段，回退 qdrant")
            store_type = "qdrant"
        else:
            logger.info("【向量库】使用 Milvus 后端 | url=%s | collection=%s", milvus.url, milvus.collection)
            return MilvusClient(
                url=milvus.url,
                collection=milvus.collection,
                entity_collection=milvus.entity_collection,
                vector_size=milvus.vector_size,
                metric_type=milvus.metric_type,
                api_key=milvus.api_key,
                timeout_ms=milvus.timeout_ms,
                enabled=milvus.enabled,
                allow_memory_fallback=settings.pipeline.allow_in_memory_index_fallback,
            )

    from app.infra.storage import QdrantClient

    logger.info("【向量库】使用 Qdrant 后端 | url=%s | collection=%s", settings.qdrant.url, settings.qdrant.chunk_collection)
    return QdrantClient(
        url=settings.qdrant.url,
        collection=settings.qdrant.chunk_collection,
        entity_collection=settings.qdrant.entity_collection,
        api_key=settings.qdrant.api_key,
        timeout_ms=settings.qdrant.timeout_ms,
        vector_size=settings.qdrant.vector_size,
        distance=settings.qdrant.distance,
        enabled=settings.qdrant.enabled,
        allow_memory_fallback=settings.pipeline.allow_in_memory_index_fallback,
    )
