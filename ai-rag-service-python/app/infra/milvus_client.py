"""Milvus 向量库客户端（基于 REST API v2，无新 SDK 依赖）。

与 QdrantClient 满足同一 VectorStore 协议，由 vector_store.create_vector_store 工厂按
VECTOR_STORE_TYPE 创建。数据模型对齐 Qdrant：
- 主键 = chunk_id（VarChar），vector 字段 = embedding；
- 其余 payload（kb_id/item_id/title/chunk_text/is_effective/...）存 Milvus 动态字段 $meta，
  检索时通过 outputFields 取回，等价于 Qdrant 的 payload；
- 版本切换：Qdrant 用 alias，Milvus 用 {collection}{version_suffix} 独立集合 + 写入切换；
  set_effective_version 就地改 is_effective 动态字段（query + update）。

设计取舍：用 HTTP REST 而非 pymilvus SDK，避免引入 gRPC/protobuf 重依赖与版本兼容风险，
与 Java 侧 MilvusGateway 的 HTTP 直查风格对称。失败降级策略与 QdrantClient 一致
（allow_memory_fallback 时跳过写入，否则抛 StorageUnavailableError）。
"""

from __future__ import annotations

import asyncio
import logging
import uuid
from typing import Any

import httpx

from app.infra.storage import StorageUnavailableError

logger = logging.getLogger(__name__)

# 动态字段白名单：写入时作为 entity 顶层字段（Milvus 会收进 $meta），检索时按原名取回。
_PAYLOAD_KEYS = (
    "chunk_id", "item_id", "kb_id", "team_id", "title", "item_title", "chunk_text", "chunk_type",
    "chunk_no", "section_title", "knowledge_type", "version_no", "is_effective",
    "embedding_model", "embedding_version", "source_type", "source_ref", "source_url",
    "image_url", "image_object_key", "source_page", "ext_attrs",
)


def _esc(value: str) -> str:
    """转义 Milvus 布尔表达式里的字符串字面量。"""
    return value.replace("\\", "\\\\").replace('"', '\\"')


class MilvusClient:
    def __init__(
        self,
        url: str = "http://localhost:19530",
        collection: str = "rag-chunk",
        entity_collection: str = "rag-entity",
        vector_size: int = 3072,
        metric_type: str = "COSINE",
        api_key: str | None = None,
        timeout_ms: int = 3000,
        enabled: bool = False,
        allow_memory_fallback: bool = False,
    ) -> None:
        self.url = url.rstrip("/")
        self.collection = collection
        self.entity_collection = entity_collection
        self.vector_size = vector_size
        self.metric_type = metric_type.upper() if metric_type else "COSINE"
        self.api_key = api_key
        self.timeout_ms = timeout_ms
        self.enabled = enabled
        self.allow_memory_fallback = allow_memory_fallback
        self._memory_mode = not enabled
        self._client: httpx.AsyncClient | None = None
        self._initialized_collections: set[str] = set()

    # ---- HTTP 基础 ----
    def _ensure_http(self) -> httpx.AsyncClient:
        if self._client is None:
            self._client = httpx.AsyncClient(timeout=self.timeout_ms / 1000)
        return self._client

    def _headers(self) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if self.api_key:
            headers["Authorization"] = f"Bearer {self.api_key}"
        return headers

    async def _post(self, path: str, body: dict) -> dict:
        """调用 REST v2 端点，返回 data 字段；非 0 code 抛异常。"""
        client = self._ensure_http()
        resp = await client.post(
            self.url + path, json=body, headers=self._headers(),
        )
        resp.raise_for_status()
        payload = resp.json()
        if payload.get("code") not in (0, None):
            raise RuntimeError(f"Milvus error {payload.get('code')}: {payload.get('message')}")
        return payload.get("data") or {}

    async def close(self) -> None:
        client = self._client
        self._client = None
        if client is not None:
            await client.aclose()

    # ---- collection 管理 ----
    async def _has_collection(self, name: str) -> bool:
        data = await self._post("/v2/vectordb/collections/has", {"collectionName": name})
        return bool(data.get("hasCollection", False))

    async def _ensure_collection(self, name: str, dim: int | None = None) -> None:
        if name in self._initialized_collections:
            return
        dim = dim or self.vector_size
        if not await self._has_collection(name):
            await self._post("/v2/vectordb/collections/create", {
                "collectionName": name,
                "dimension": dim,
                "metricType": self.metric_type,
                "idType": "VarChar",
                "primaryFieldName": "chunk_id",
                "vectorFieldName": "vector",
                "params": {"enableDynamicField": True},
            })
            logger.info("【Milvus】collection 已创建 | name=%s | dim=%d | metric=%s", name, dim, self.metric_type)
        # 写入/检索前必须 load
        await self._post("/v2/vectordb/collections/load", {"collectionName": name})
        self._initialized_collections.add(name)

    async def ensure_dimension(self, dim: int) -> bool:
        """维度不匹配返回 False（不删库重建，多 KB 共享 collection 的安全约束同 Qdrant）。"""
        if self._memory_mode:
            return False
        try:
            await self._ensure_collection(self.collection, dim)
            return True
        except Exception as exc:  # noqa: BLE001
            logger.warning("【Milvus】ensure_dimension 失败 | reason=%s", exc)
            return False

    async def collection_exists(self, version_suffix: str) -> bool:
        if self._memory_mode:
            return False
        name = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        try:
            return await self._has_collection(name)
        except Exception:
            return False

    async def delete_collection(self, version_suffix: str) -> bool:
        if self._memory_mode:
            return False
        name = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        try:
            await self._post("/v2/vectordb/collections/drop", {"collectionName": name})
            self._initialized_collections.discard(name)
            return True
        except Exception as exc:  # noqa: BLE001
            logger.warning("【Milvus】删除 collection 失败 | name=%s | reason=%s", name, exc)
            return False

    async def switch_version(self, version_suffix: str) -> bool:
        """Milvus 无 alias；版本切换由 set_effective_version 就地完成，此处仅确保目标集合就绪。"""
        if self._memory_mode:
            return False
        name = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        try:
            await self._ensure_collection(name)
            return True
        except Exception as exc:  # noqa: BLE001
            logger.warning("【Milvus】switch_version 失败 | name=%s | reason=%s", name, exc)
            return False

    # ---- chunk 写入 ----
    def _to_entity(self, chunk: dict) -> dict:
        entity: dict[str, Any] = {
            "chunk_id": str(chunk.get("chunk_id", "")),
            "vector": chunk.get("embedding") or [0.0] * self.vector_size,
        }
        for key in _PAYLOAD_KEYS:
            if key == "chunk_id" or key not in chunk or chunk[key] is None:
                continue
            entity[key] = chunk[key]
        return entity

    async def upsert_chunks(self, chunks: list[dict], version_suffix: str = "") -> int:
        if not chunks:
            return 0
        if self._memory_mode:
            if self.allow_memory_fallback:
                logger.warning("【Milvus】不可用，内存降级跳过写入 | chunks=%d", len(chunks))
                return 0
            raise StorageUnavailableError(f"Milvus 不可用，无法写入 {len(chunks)} 个分块")
        collection = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        await self._ensure_collection(collection)
        # Milvus upsert：同主键覆盖写入，天然幂等
        await self._post("/v2/vectordb/entities/upsert", {
            "collectionName": collection,
            "data": [self._to_entity(c) for c in chunks],
        })
        logger.info("【Milvus】写入 | chunks=%d | collection=%s", len(chunks), collection)
        return len(chunks)

    async def delete_by_ids(self, chunk_ids: list[str]) -> int:
        if not chunk_ids or self._memory_mode:
            return 0
        expr = "chunk_id in [" + ",".join(f'"{_esc(c)}"' for c in chunk_ids) + "]"
        await self._post("/v2/vectordb/entities/delete", {
            "collectionName": self.collection, "filter": expr,
        })
        return len(chunk_ids)

    async def delete_by_item_id(self, item_id: str, version_suffix: str = "") -> int:
        if self._memory_mode:
            return 0
        collection = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        if not await self._has_collection(collection):
            return 0
        await self._post("/v2/vectordb/entities/delete", {
            "collectionName": collection,
            "filter": f'item_id == "{_esc(item_id)}"',
        })
        return 1

    async def delete_orphan_points(self, batch_size: int = 256) -> int:
        if self._memory_mode:
            return 0
        # 缺 item_id：动态字段不存在，用 is null 过滤（需 dynamic field）
        await self._post("/v2/vectordb/entities/delete", {
            "collectionName": self.collection, "filter": "item_id == null",
        })
        return 0

    async def count_points_by_item(self, item_id: str) -> int:
        if self._memory_mode:
            return 0
        data = await self._post("/v2/vectordb/entities/count", {
            "collectionName": self.collection,
            "filter": f'item_id == "{_esc(item_id)}"',
        })
        return int(data.get("count", 0))

    async def list_chunk_ids_by_item(self, item_id: str) -> list[str] | None:
        """列出指定 item 在 Milvus 中的 chunk_id 集合，供集合级一致性巡检。

        返回 None 表示不可列举（内存降级/接口失败/超过单次 query 上限）。
        """
        if self._memory_mode:
            return None
        limit = 16384
        try:
            data = await self._post("/v2/vectordb/entities/query", {
                "collectionName": self.collection,
                "filter": f'item_id == "{_esc(item_id)}"',
                "outputFields": ["chunk_id"],
                "limit": limit,
            })
            rows = data if isinstance(data, list) else (data.get("data") or [])
            if len(rows) >= limit:
                logger.warning("【Milvus】chunk_id 列举达到上限，跳过集合级对比 | item_id=%s | limit=%d", item_id, limit)
                return None
            return [str(row.get("chunk_id")) for row in rows if row and row.get("chunk_id")]
        except Exception as exc:  # noqa: BLE001
            logger.warning("【Milvus】列举 chunk_id 失败，回退计数对比 | item_id=%s | reason=%s", item_id, exc)
            return None

    async def set_effective_version(self, item_id: str, version_no: int) -> None:
        if self._memory_mode:
            return
        # 先把该 item 全部置 0，再把目标版本置 1（与 Qdrant 两阶段一致）
        for target, value in ((None, 0), (version_no, 1)):
            filter_expr = f'item_id == "{_esc(item_id)}"'
            if target is not None:
                filter_expr += f" and version_no == {int(target)}"
            # REST v2 无 update 端点：用 query 取主键再 upsert 覆盖（携带原向量代价高），
            # 这里走 Milvus 的 update 表达式端点（部分版本支持）。
            try:
                await self._post("/v2/vectordb/entities/update", {
                    "collectionName": self.collection,
                    "filter": filter_expr,
                    "data": {"is_effective": value},
                })
            except Exception as exc:  # noqa: BLE001
                logger.warning("【Milvus】set_effective_version 更新失败，版本切换可能延迟 | reason=%s", exc)
                return

    # ---- chunk 检索 ----
    async def search_chunks(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 10,
        extra_filter: dict | None = None,
    ) -> list[dict]:
        if self._memory_mode:
            return []
        try:
            clauses: list[str] = []
            if kb_ids:
                clauses.append("kb_id in [" + ",".join(f'"{_esc(str(k))}"' for k in kb_ids) + "]")
            # is_effective 排除 0；存量无该字段的动态字段不命中 0，天然兼容
            clauses.append("is_effective != 0")
            if extra_filter and extra_filter.get("must"):
                for clause in extra_filter["must"]:
                    expr = _translate_filter_clause(clause)
                    if expr:
                        clauses.append(expr)
            body: dict[str, Any] = {
                "collectionName": self.collection,
                "data": [query_vector],
                "annsField": "vector",
                "filter": " and ".join(clauses),
                "limit": top_k,
                "outputFields": list(_PAYLOAD_KEYS),
            }
            data = await self._post("/v2/vectordb/entities/search", body)
            hits = data.get("data") or data.get("result") or []
            return [
                {
                    **{k: h.get(k) for k in _PAYLOAD_KEYS if k in h},
                    "score": h.get("distance", h.get("score", 0.0)),
                    "recall_source": "vector",
                }
                for h in hits
            ]
        except Exception:  # noqa: BLE001
            logger.error("【Milvus】检索失败，返回空列表")
            return []

    # ---- Entity Vector（GraphRAG 实体锚定） ----
    async def upsert_entities(self, entities: list[dict]) -> int:
        if not entities or self._memory_mode:
            return 0
        await self._ensure_collection(self.entity_collection, dim=len(entities[0].get("embedding") or [0.0] * self.vector_size))
        rows = []
        for e in entities:
            eid = uuid.uuid5(uuid.NAMESPACE_DNS, f"rag-entity:{e.get('kb_id')}:{e.get('name')}:{e.get('type')}").hex
            rows.append({
                "chunk_id": eid,
                "vector": e.get("embedding") or [0.0] * self.vector_size,
                "name": e.get("name"), "type": e.get("type"),
                "description": e.get("description"), "kb_id": str(e.get("kb_id", "")),
            })
        await self._post("/v2/vectordb/entities/upsert", {
            "collectionName": self.entity_collection, "data": rows,
        })
        return len(entities)

    async def search_entities(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 20,
    ) -> list[dict]:
        if self._memory_mode:
            return []
        try:
            clauses = []
            if kb_ids:
                clauses.append("kb_id in [" + ",".join(f'"{_esc(str(k))}"' for k in kb_ids) + "]")
            data = await self._post("/v2/vectordb/entities/search", {
                "collectionName": self.entity_collection,
                "data": [query_vector], "annsField": "vector",
                "filter": " and ".join(clauses) if clauses else "",
                "limit": top_k,
                "outputFields": ["chunk_id", "name", "type", "description", "kb_id"],
            })
            hits = data.get("data") or data.get("result") or []
            return [
                {
                    "name": h.get("name"), "type": h.get("type"),
                    "description": h.get("description"), "kb_id": h.get("kb_id"),
                    "score": h.get("distance", h.get("score", 0.0)),
                }
                for h in hits
            ]
        except Exception:  # noqa: BLE001
            logger.error("【Milvus】实体检索失败，返回空列表")
            return []

    async def delete_entities_by_kb_id(self, kb_id: str) -> int:
        if not kb_id or self._memory_mode:
            return 0
        if not await self._has_collection(self.entity_collection):
            return 0
        await self._post("/v2/vectordb/entities/delete", {
            "collectionName": self.entity_collection,
            "filter": f'kb_id == "{_esc(kb_id)}"',
        })
        return 1

    async def delete_entities_by_ids(self, entities: list[dict]) -> int:
        if not entities or self._memory_mode:
            return 0
        exprs = []
        for e in entities:
            eid = uuid.uuid5(uuid.NAMESPACE_DNS, f"rag-entity:{e.get('kb_id')}:{e.get('name')}:{e.get('type')}").hex
            exprs.append(f'chunk_id == "{eid}"')
        await self._post("/v2/vectordb/entities/delete", {
            "collectionName": self.entity_collection,
            "filter": " or ".join(exprs),
        })
        return len(entities)


def _translate_filter_clause(clause: dict) -> str | None:
    """把 Python 侧标准过滤子句翻译为 Milvus 表达式（尽力而为，未知类型忽略）。"""
    if not isinstance(clause, dict):
        return None
    key = clause.get("key")
    if not key or key not in _PAYLOAD_KEYS:
        return None
    match = clause.get("match")
    if isinstance(match, dict) and "any" in match:
        vals = match["any"]
        # 数值型动态字段（如 team_id）按数值字面量生成，避免数字/字符串类型不匹配
        if vals and all(isinstance(v, (int, float)) and not isinstance(v, bool) for v in vals):
            return f"{key} in [" + ",".join(str(v) for v in vals) + "]"
        return f'{key} in [' + ",".join(f'"{_esc(str(v))}"' for v in vals) + "]"
    if isinstance(match, dict) and "value" in match:
        v = match["value"]
        if isinstance(v, (int, float)):
            return f"{key} == {v}"
        return f'{key} == "{_esc(str(v))}"'
    return None
