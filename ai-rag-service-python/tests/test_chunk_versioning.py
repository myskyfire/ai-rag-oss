"""多版本 chunk 隔离测试。

覆盖：
- Qdrant payload / ES doc 写入包含 version_no + is_effective；
- set_effective_version 两阶段翻转（先全体置 0，再目标版本置 1）；
- 存量 chunk 缺省 is_effective=1（向后兼容）。
"""
import pytest
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

from app.infra.storage import QdrantClient, OpenSearchClient
from app.infra.mysql_client import MySQLClient


@pytest.mark.anyio
async def test_qdrant_payload_carries_version_fields() -> None:
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    raw = MagicMock()
    raw.upsert.return_value = None
    client._client = raw  # 跳过连接初始化

    chunk = {
        "chunk_id": "item-1-v2-c0001-abcdef12",
        "content": "hello",
        "title": "t",
        "chunk_type": "text",
        "chunk_no": 1,
        "version_no": 2,
        "is_effective": 1,
        "embedding": [0.1, 0.2, 0.3, 0.4],
    }
    written = await client.upsert_chunks([chunk])
    assert written == 1

    points = raw.upsert.call_args.kwargs["points"]
    payload = points[0].payload
    assert payload["version_no"] == 2
    assert payload["is_effective"] == 1


@pytest.mark.anyio
async def test_qdrant_payload_defaults_effective_for_legacy_chunk() -> None:
    """存量 chunk 不带 is_effective 时，写入默认 1，保证旧数据仍可召回。"""
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    raw = MagicMock()
    raw.upsert.return_value = None
    client._client = raw

    chunk = {
        "chunk_id": "legacy-1",
        "content": "hello",
        "title": "t",
        "chunk_type": "text",
        "embedding": [0.1, 0.2, 0.3, 0.4],
    }
    await client.upsert_chunks([chunk])
    payload = raw.upsert.call_args.kwargs["points"][0].payload
    assert payload["version_no"] == 1
    assert payload["is_effective"] == 1


@pytest.mark.anyio
async def test_qdrant_set_effective_version_two_phase() -> None:
    """切换生效版本：两次 set_payload —— 先全体置 0，再目标版本置 1。"""
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    raw = MagicMock()
    raw.set_payload.return_value = None
    client._client = raw

    await client.set_effective_version("item-1", 3)

    assert raw.set_payload.call_count == 2
    first = raw.set_payload.call_args_list[0].kwargs
    second = raw.set_payload.call_args_list[1].kwargs
    assert first["payload"] == {"is_effective": 0}
    assert second["payload"] == {"is_effective": 1}


@pytest.mark.anyio
async def test_opensearch_set_effective_version_two_phase() -> None:
    client = OpenSearchClient(
        host="127.0.0.1", port=19200, chunk_index="test-chunk",
        enabled=True,
    )
    raw = MagicMock()
    raw.update_by_query.return_value = {"updated": 1}
    client._client = raw

    await client.set_effective_version("item-1", 2)

    assert raw.update_by_query.call_count == 2
    first = raw.update_by_query.call_args_list[0].kwargs
    second = raw.update_by_query.call_args_list[1].kwargs
    assert first["script"]["source"] == "ctx._source.is_effective = 0"
    assert second["script"]["source"] == "ctx._source.is_effective = 1"
    assert "version_no" in str(second["query"])


@pytest.mark.anyio
async def test_qdrant_search_excludes_ineffective_versions() -> None:
    """Qdrant 检索必须用 must_not 排除 is_effective=0 的历史版本。"""
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    raw = MagicMock()
    raw.query_points.return_value = SimpleNamespace(points=[])
    client._client = raw

    await client.search_chunks([0.1, 0.2, 0.3, 0.4], ["1"], top_k=5)

    qf = raw.query_points.call_args.kwargs["query_filter"]
    must_not = qf.must_not
    assert must_not is not None
    assert must_not[0].key == "is_effective"
    assert must_not[0].match.value == 0


@pytest.mark.anyio
async def test_opensearch_search_excludes_ineffective_versions() -> None:
    """ES 检索 body 必须含 must_not term is_effective=0。"""
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="test-chunk", enabled=True)
    raw = MagicMock()
    raw.search.return_value = {"hits": {"hits": []}}
    client._client = raw

    await client.search_chunks("测试", ["1"], top_k=5)

    query = raw.search.call_args.kwargs["query"]
    assert {"term": {"is_effective": 0}} in query["bool"]["must_not"]


@pytest.mark.anyio
async def test_mysql_set_effective_version_two_updates() -> None:
    """MySQL 生效版本切换：先把全体置 0，再把目标版本置 1。"""
    client = MySQLClient(host="127.0.0.1", port=3306, database="rag", username="root", enabled=True)
    cur = MagicMock()
    cur.rowcount = 2
    cur.execute = AsyncMock()

    class _CursorCtx:
        async def __aenter__(self):
            return cur
        async def __aexit__(self, *args):
            return None

    class _ConnCtx:
        async def __aenter__(self):
            return self
        async def __aexit__(self, *args):
            return None
        def cursor(self, *args, **kwargs):
            return _CursorCtx()

    pool = MagicMock()
    pool.acquire = lambda: _ConnCtx()
    client._pool = pool
    client._memory_mode = False

    updated = await client.set_effective_version("item-1", 3)

    assert updated == 2
    assert cur.execute.call_count == 2
    first_sql = cur.execute.call_args_list[0].args[0]
    second_sql = cur.execute.call_args_list[1].args[0]
    assert "is_effective = 0" in first_sql
    assert "is_effective != 0" in first_sql
    assert "is_effective = 1" in second_sql
    assert "version_no = %s" in second_sql
    assert cur.execute.call_args_list[0].args[1] == ("item-1",)
    assert cur.execute.call_args_list[1].args[1] == ("item-1", 3)
