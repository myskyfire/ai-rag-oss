from __future__ import annotations

from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

from app.worker.ingest.ingest_dispatcher import IngestDispatcher, build_stable_chunk_id


def _make_dispatcher(*, graph_rag_enabled: bool) -> IngestDispatcher:
    """绕过 IngestDispatcher.__init__ 的完整初始化，仅装配删除链路所需依赖。"""
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._graph_rag_enabled = graph_rag_enabled
    dispatcher._neo4j_client = MagicMock()
    dispatcher._qdrant_client = MagicMock()
    dispatcher._opensearch_client = MagicMock()
    return dispatcher


@pytest.fixture
def no_sleep(monkeypatch) -> None:
    async def _fake_sleep(_: float) -> None:
        return None

    monkeypatch.setattr("app.worker.ingest.ingest_dispatcher.asyncio.sleep", _fake_sleep)


@pytest.mark.anyio
async def test_delete_graph_retry_succeeds_after_transient_failures(no_sleep) -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=True)
    dispatcher._neo4j_client.delete_by_item_id = AsyncMock(side_effect=[
        Exception("neo4j 瞬时不可用 #1"),
        Exception("neo4j 瞬时不可用 #2"),
        {"deleted_chunks": 5, "orphan_entities": [{"name": "E", "type": "T", "kb_id": "k"}]},
    ])

    result = await dispatcher._delete_graph_with_retry(item_id="123")

    assert result["success"] is True
    assert result["orphan_entities"] == [{"name": "E", "type": "T", "kb_id": "k"}]
    assert dispatcher._neo4j_client.delete_by_item_id.await_count == 3


@pytest.mark.anyio
async def test_delete_graph_retry_returns_failure_after_exhausted(no_sleep) -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=True)
    dispatcher._neo4j_client.delete_by_item_id = AsyncMock(side_effect=Exception("neo4j 持续不可用"))

    result = await dispatcher._delete_graph_with_retry(item_id="123")

    assert result["success"] is False
    assert "neo4j 持续不可用" in result["error"]
    assert dispatcher._neo4j_client.delete_by_item_id.await_count == 3


@pytest.mark.anyio
async def test_delete_index_writes_neo4j_compensation_after_retries_exhausted(no_sleep) -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=True)
    dispatcher._neo4j_client.delete_by_item_id = AsyncMock(side_effect=Exception("neo4j 持续不可用"))
    dispatcher._qdrant_client.delete_by_item_id = AsyncMock(return_value=1)
    dispatcher._opensearch_client.delete_by_item_id = AsyncMock(return_value=1)
    mysql_client = MagicMock()
    mysql_client.write_compensation_record = AsyncMock()

    task = {"task_code": "tc", "task_type": "cleanup", "payload": {
        "itemId": "123", "kbId": "kb-1", "configSnapshot": {"enableGraph": True}}}
    await dispatcher.handle_delete_index(task, mysql_client=mysql_client)

    mysql_client.write_compensation_record.assert_awaited_once()
    _, kwargs = mysql_client.write_compensation_record.call_args
    assert kwargs["replica_type"] == "neo4j"
    assert kwargs["item_id"] == "123"
    assert kwargs["chunk_ids"] == ["item:123"]


@pytest.mark.anyio
async def test_delete_index_skips_graph_when_graph_rag_disabled() -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=False)
    dispatcher._qdrant_client.delete_by_item_id = AsyncMock(return_value=1)
    dispatcher._opensearch_client.delete_by_item_id = AsyncMock(return_value=1)
    dispatcher._neo4j_client.delete_by_item_id = AsyncMock()
    dispatcher._qdrant_client.delete_entities_by_ids = AsyncMock()
    mysql_client = MagicMock()
    mysql_client.write_compensation_record = AsyncMock()

    task = {"task_code": "tc", "task_type": "cleanup", "payload": {"itemId": "123", "kbId": "kb-1"}}
    await dispatcher.handle_delete_index(task, mysql_client=mysql_client)

    dispatcher._neo4j_client.delete_by_item_id.assert_not_awaited()
    dispatcher._qdrant_client.delete_entities_by_ids.assert_not_awaited()
    mysql_client.write_compensation_record.assert_not_awaited()


@pytest.mark.anyio
async def test_delete_index_by_vector_ids_syncs_chunk_graph(no_sleep) -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=True)
    dispatcher._neo4j_client.delete_by_chunk_ids = AsyncMock(
        return_value={"deleted_chunks": 2, "orphan_entities": [{"name": "E", "type": "T", "kb_id": "k"}]}
    )
    dispatcher._qdrant_client.delete_by_ids = AsyncMock(return_value=2)
    dispatcher._opensearch_client.delete_by_ids = AsyncMock(return_value=2)
    dispatcher._qdrant_client.delete_entities_by_ids = AsyncMock(return_value=1)
    mysql_client = MagicMock()
    mysql_client.write_compensation_record = AsyncMock()

    task = {
        "task_code": "tc",
        "task_type": "delete_index",
        "item_id": "123",
        "payload": {"itemId": "123", "kbId": "kb-1", "vectorIds": ["chunk-1", "chunk-2"],
                    "configSnapshot": {"enableGraph": True}},
    }
    await dispatcher.handle_delete_index(task, mysql_client=mysql_client)

    dispatcher._neo4j_client.delete_by_chunk_ids.assert_awaited_once_with(["chunk-1", "chunk-2"])
    dispatcher._qdrant_client.delete_entities_by_ids.assert_awaited_once_with(
        [{"name": "E", "type": "T", "kb_id": "k"}]
    )
    mysql_client.write_compensation_record.assert_not_awaited()


def test_delete_by_item_cypher_is_parameterized_and_restricted() -> None:
    from app.infra.neo4j_client import _DELETE_BY_ITEM_ID

    # 仅按受限的 Document.item_id 参数化匹配，禁止拼接任意 Cypher 或图内部 ID
    assert "MATCH (d:Document {item_id: $item_id})" in _DELETE_BY_ITEM_ID
    assert "$item_id" in _DELETE_BY_ITEM_ID


def test_delete_by_item_cypher_preserves_chunks_for_count() -> None:
    from app.infra.neo4j_client import _DELETE_BY_CHUNK_IDS, _DELETE_BY_ITEM_ID

    for query in (_DELETE_BY_ITEM_ID, _DELETE_BY_CHUNK_IDS):
        # 删除计数与孤儿实体元数据必须在 FOREACH DELETE 之前物化，
        # 否则 RETURN 阶段读取已删除节点会触发 EntityNotFound。
        assert "size(chunks) AS deleted_chunks" in query
        assert "orphan_entities" in query
        # 孤儿实体 map 投影必须先于 FOREACH 删除出现，避免读取被删节点
        assert query.index("{name: e.name, type: e.type, kb_id: e.kb_id}") < query.index("FOREACH (e IN orphans")


@pytest.mark.anyio
async def test_delete_index_prefers_chunk_ids_for_neo4j_graph_deletion(no_sleep) -> None:
    dispatcher = _make_dispatcher(graph_rag_enabled=True)
    dispatcher._neo4j_client.delete_by_chunk_ids = AsyncMock(
        return_value={"deleted_chunks": 1, "orphan_entities": []}
    )
    dispatcher._qdrant_client.delete_by_ids = AsyncMock(return_value=1)
    dispatcher._opensearch_client.delete_by_ids = AsyncMock(return_value=1)
    mysql_client = MagicMock()
    mysql_client.write_compensation_record = AsyncMock()

    task = {
        "task_code": "tc",
        "task_type": "delete_index",
        "item_id": "123",
        "payload": {
            "itemId": "123",
            "kbId": "kb-1",
            "vectorIds": ["vec-1"],
            "chunkIds": ["chunk-1"],
            "configSnapshot": {"enableGraph": True},
        },
    }
    await dispatcher.handle_delete_index(task, mysql_client=mysql_client)

    # Neo4j 图删除必须使用真实 chunk_id，向量索引删除才用 vector_id，二者不可混用
    dispatcher._neo4j_client.delete_by_chunk_ids.assert_awaited_once_with(["chunk-1"])
    dispatcher._qdrant_client.delete_by_ids.assert_awaited_once_with(["vec-1"])
    dispatcher._opensearch_client.delete_by_ids.assert_awaited_once_with(["vec-1"])


@pytest.mark.anyio
async def test_reembed_rebuilds_neo4j_graph_after_index_rebuild(no_sleep) -> None:
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._graph_rag_enabled = True
    dispatcher._qdrant_client = MagicMock()
    dispatcher._qdrant_client.ensure_dimension = AsyncMock()
    dispatcher._qdrant_client.delete_by_item_id = AsyncMock()
    dispatcher._opensearch_client = MagicMock()
    dispatcher._opensearch_client.delete_by_item_id = AsyncMock()
    dispatcher._neo4j_client = MagicMock()
    dispatcher._embedding_client = MagicMock()
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.1, 0.2]])

    runtime_config = MagicMock()
    runtime_config.embedding_model = "m"
    runtime_config.effective_config_version = "v1"
    runtime_config.raw_extra = {"graphConfig": {"enabled": True}}
    # 图谱是 KB 级开关：model_dump() 必须带 enable_graph=True，删除/写回两条图链路才启用
    runtime_config.model_dump.return_value = {"enable_graph": True}

    dispatcher._resolve_runtime_config = MagicMock(return_value=runtime_config)
    dispatcher._delete_graph_with_retry = AsyncMock(return_value={"success": True, "orphan_entities": []})
    dispatcher._cleanup_orphan_entity_vectors = AsyncMock()
    dispatcher._protected_dual_write = AsyncMock(return_value=SimpleNamespace(
        qdrant_chunk_ids=["chunk-1"], opensearch_chunk_ids=["chunk-1"],
        qdrant_degraded=False, opensearch_degraded=False,
    ))
    dispatcher._write_graph = AsyncMock(return_value={"enabled": True, "entities": 1})

    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[{
        "chunk_no": 1,
        "chunk_type": "text",
        "section_title": "t",
        "chunk_text": "hello",
        "version_no": 1,
    }])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "knowledge_type": "document"})
    mysql_client.save_chunks = AsyncMock(return_value=1)

    task = {"task_code": "reembed-1", "task_type": "reembed", "payload": {"itemId": "123", "kbId": "kb-1"}}

    result = await dispatcher._reembed_from_chunks(task, mysql_client)

    dispatcher._delete_graph_with_retry.assert_awaited_once_with(item_id="123")
    dispatcher._write_graph.assert_awaited_once_with(
        [{
            "item_id": "123",
            "kb_id": "kb-1",
            "chunk_no": 1,
            "chunk_type": "text",
            "title": "t",
            "section_title": "t",
            "content": "hello",
            "chunk_text": "hello",
            "chunk_id": build_stable_chunk_id("123", 1, "t", "hello"),
            "version_no": 1,
            "is_effective": 1,
            "embedding_model": "m",
            "embedding_version": "v1",
            "knowledge_type": "document",
            "embedding": [0.1, 0.2],
        }],
        "kb-1",
        "123",
        "reembed-1",
        "doc",
        graph_config={"enabled": True},
        knowledge_base_config={"enable_graph": True},
    )
    assert result["graph"]["enabled"] is True
