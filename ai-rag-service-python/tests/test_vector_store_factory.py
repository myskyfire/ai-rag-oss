"""向量库工厂与 Milvus 客户端测试。

工厂：默认 qdrant、milvus 分支、未配置回退、未知值回退。
MilvusClient：用假 httpx 验证 REST v2 调用格式（collection/upsert/search/delete），
不依赖真实 Milvus 服务。
"""

from types import SimpleNamespace

import pytest

from app.infra.vector_store import create_vector_store, VectorStore
from app.infra.storage import QdrantClient
from app.infra.milvus_client import MilvusClient


def _settings(store_type: str, milvus: bool = True) -> SimpleNamespace:
    qdrant = SimpleNamespace(
        url="http://q:6333", chunk_collection="rag-chunk", entity_collection="rag-entity",
        api_key=None, timeout_ms=3000, vector_size=4, distance="COSINE", enabled=True,
    )
    m = SimpleNamespace(
        url="http://m:19530", collection="milvus-chunk", entity_collection="milvus-entity",
        vector_size=4, metric_type="COSINE", api_key=None, timeout_ms=3000, enabled=True,
    ) if milvus else None
    return SimpleNamespace(
        qdrant=qdrant, milvus=m, vector_store_type=store_type,
        pipeline=SimpleNamespace(allow_in_memory_index_fallback=False),
    )


def test_factory_defaults_to_qdrant() -> None:
    store = create_vector_store(_settings("qdrant"))
    assert isinstance(store, QdrantClient)
    assert isinstance(store, VectorStore)


def test_factory_creates_milvus() -> None:
    store = create_vector_store(_settings("milvus"))
    assert isinstance(store, MilvusClient)
    assert isinstance(store, VectorStore)


def test_factory_falls_back_when_milvus_unconfigured() -> None:
    store = create_vector_store(_settings("milvus", milvus=False))
    assert isinstance(store, QdrantClient)


def test_factory_falls_back_on_unknown_type() -> None:
    store = create_vector_store(_settings("postgres"))
    assert isinstance(store, QdrantClient)


class FakeResp:
    def __init__(self, payload: dict) -> None:
        self._payload = payload

    def raise_for_status(self) -> None:
        pass

    def json(self) -> dict:
        return self._payload


class FakeHttp:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict]] = []
        self.has_collection = False

    async def post(self, url: str, json: dict, headers: dict) -> FakeResp:
        self.calls.append((url, json))
        if url.endswith("/collections/has"):
            return FakeResp({"code": 0, "data": {"hasCollection": self.has_collection}})
        if url.endswith("/entities/search"):
            return FakeResp({"code": 0, "data": {"data": [
                {"chunk_id": "c1", "kb_id": "1", "chunk_text": "hi", "distance": 0.9}
            ]}})
        if url.endswith("/entities/count"):
            return FakeResp({"code": 0, "data": {"count": 3}})
        return FakeResp({"code": 0, "data": {}})

    async def aclose(self) -> None:
        pass


@pytest.mark.anyio
async def test_milvus_upsert_and_search_call_correct_endpoints() -> None:
    client = MilvusClient(url="http://m:19530", collection="rag-chunk", vector_size=4, enabled=True)
    fake = FakeHttp()
    client._client = fake  # type: ignore[assignment]

    written = await client.upsert_chunks([
        {"chunk_id": "c1", "item_id": "i1", "kb_id": "1", "content": "hi",
         "embedding": [0.1, 0.2, 0.3, 0.4], "is_effective": 1}
    ])
    assert written == 1
    paths = [p for p, _ in fake.calls]
    assert any(p.endswith("/collections/create") for p in paths)
    assert any(p.endswith("/collections/load") for p in paths)
    assert any(p.endswith("/entities/upsert") for p in paths)

    hits = await client.search_chunks([0.1, 0.2, 0.3, 0.4], kb_ids=["1"], top_k=5)
    assert len(hits) == 1
    assert hits[0]["chunk_id"] == "c1"
    assert hits[0]["score"] == 0.9
    assert hits[0]["recall_source"] == "vector"
    search_body = [b for p, b in fake.calls if p.endswith("/entities/search")][0]
    assert search_body["annsField"] == "vector"
    assert "is_effective != 0" in search_body["filter"]
    assert "kb_id in [\"1\"]" in search_body["filter"]


@pytest.mark.anyio
async def test_milvus_disabled_without_fallback_raises() -> None:
    client = MilvusClient(url="http://m:19530", vector_size=4, enabled=False)
    with pytest.raises(Exception):
        await client.upsert_chunks([{"chunk_id": "c1", "embedding": [0.0] * 4}])


@pytest.mark.anyio
async def test_milvus_disabled_with_fallback_skips() -> None:
    client = MilvusClient(url="http://m:19530", vector_size=4, enabled=False, allow_memory_fallback=True)
    assert await client.upsert_chunks([{"chunk_id": "c1", "embedding": [0.0] * 4}]) == 0
