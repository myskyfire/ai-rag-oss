import pytest
from types import SimpleNamespace
from unittest.mock import MagicMock

from app.infra.storage import ObjectStorageClient, OpenSearchClient, QdrantClient, StorageUnavailableError


@pytest.mark.anyio
async def test_object_storage_falls_back_to_memory_when_endpoint_unavailable() -> None:
    client = ObjectStorageClient(endpoint="http://127.0.0.1:19000", bucket="ai-rag")

    locator = await client.save_text("raw/test.txt", "hello world")
    loaded = await client.load_text(locator)

    assert locator == "raw/test.txt"
    assert loaded == "hello world"


@pytest.mark.anyio
async def test_qdrant_disabled_without_fallback_raises() -> None:
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4)

    with pytest.raises(StorageUnavailableError):
        await client.upsert_chunks(
            [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text", "embedding": [0.1, 0.2, 0.3, 0.4]}]
        )


@pytest.mark.anyio
async def test_qdrant_skips_with_explicit_memory_fallback() -> None:
    client = QdrantClient(
        url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, allow_memory_fallback=True
    )

    count = await client.upsert_chunks(
        [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text", "embedding": [0.1, 0.2, 0.3, 0.4]}]
    )

    assert count == 0


@pytest.mark.anyio
async def test_qdrant_enabled_but_remote_unavailable_raises() -> None:
    # enabled=True 但远程不可达：初始化失败应稳定抛 StorageUnavailableError，而非返回坏 client
    client = QdrantClient(
        url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True
    )

    with pytest.raises(StorageUnavailableError):
        await client.upsert_chunks(
            [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text", "embedding": [0.1, 0.2, 0.3, 0.4]}]
        )


@pytest.mark.anyio
async def test_qdrant_enabled_but_remote_unavailable_falls_back() -> None:
    client = QdrantClient(
        url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4,
        enabled=True, allow_memory_fallback=True,
    )

    count = await client.upsert_chunks(
        [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text", "embedding": [0.1, 0.2, 0.3, 0.4]}]
    )

    assert count == 0


@pytest.mark.anyio
async def test_qdrant_initialization_logs_original_and_close_errors(caplog, monkeypatch) -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    raw_client.close.side_effect = RuntimeError("close failed")
    monkeypatch.setattr("app.infra.storage.RawQdrantClient", lambda **_kwargs: raw_client)
    monkeypatch.setattr(client, "_ensure_collection", lambda _client: (_ for _ in ()).throw(ValueError("collection failed")))

    with caplog.at_level("ERROR"):
        result = await client._ensure_client()

    assert result is None
    assert client._memory_mode is True
    assert "ValueError" in caplog.text
    assert "collection failed" in caplog.text
    assert "初始化失败后的客户端关闭异常" in caplog.text


@pytest.mark.anyio
async def test_qdrant_entity_initialization_failure_is_logged(caplog, monkeypatch) -> None:
    client = QdrantClient(enabled=True)
    monkeypatch.setattr(client, "_ensure_collection", lambda _client: None)
    monkeypatch.setattr(client, "_ensure_entity_collection", lambda _client: (_ for _ in ()).throw(RuntimeError("entity failed")))

    with caplog.at_level("ERROR"):
        result = await client._ensure_client()

    assert result is None
    assert "RuntimeError" in caplog.text
    assert "entity failed" in caplog.text


@pytest.mark.anyio
async def test_qdrant_close_does_not_replace_initialization_error(caplog, monkeypatch) -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    raw_client.close.side_effect = RuntimeError("close failure")
    monkeypatch.setattr("app.infra.storage.RawQdrantClient", lambda **_kwargs: raw_client)
    monkeypatch.setattr(client, "_ensure_collection", lambda _client: (_ for _ in ()).throw(ValueError("primary failure")))

    with caplog.at_level("ERROR"):
        result = await client._ensure_client()

    assert result is None
    assert "primary failure" in caplog.text
    assert "close failure" in caplog.text


@pytest.mark.anyio
async def test_qdrant_alias_operations_use_sdk_operation_wrappers() -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()

    client._create_alias(raw_client, "rag-entity-v1", "rag-entity")
    create_call = raw_client.update_collection_aliases.call_args.kwargs
    create_operation = create_call["change_aliases_operations"][0]
    assert create_operation.create_alias.collection_name == "rag-entity-v1"
    assert create_operation.create_alias.alias_name == "rag-entity"

    client._swap_alias(raw_client, "rag-chunk", "rag-chunk-v2", "rag-chunk-v1")
    swap_call = raw_client.update_collection_aliases.call_args.kwargs
    swap_operations = swap_call["change_aliases_operations"]
    assert swap_operations[0].create_alias.collection_name == "rag-chunk-v2"
    assert swap_operations[1].delete_alias.alias_name == "rag-chunk"


@pytest.mark.anyio
async def test_qdrant_delete_by_item_id_accepts_completed_operation() -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    raw_client.delete.return_value = SimpleNamespace(status=SimpleNamespace(value="completed"))
    client._client = raw_client

    deleted = await client.delete_by_item_id("item-1")

    assert deleted == 0
    raw_client.delete.assert_called_once()


@pytest.mark.anyio
async def test_qdrant_ensure_dimension_never_deletes_shared_collection_on_mismatch() -> None:
    """共享 collection 维度不匹配时禁止删库（否则清空其他 KB 数据）。"""
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    # 现有 collection 是 1024 维
    raw_client.get_collection.return_value = SimpleNamespace(
        config=SimpleNamespace(params=SimpleNamespace(vectors=SimpleNamespace(size=1024)))
    )
    client._client = raw_client

    rebuilt = await client.ensure_dimension(768)

    assert rebuilt is False
    raw_client.delete_collection.assert_not_called()


@pytest.mark.anyio
async def test_qdrant_delete_orphan_points_removes_only_points_without_item_id() -> None:
    """孤立脏点清理只删 payload 缺 item_id 的点，保留正常点。"""
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    orphan = SimpleNamespace(id="orphan-1", payload={})
    empty_item = SimpleNamespace(id="orphan-2", payload={"item_id": ""})
    normal = SimpleNamespace(id="normal-1", payload={"item_id": "item-1"})
    # 第一页返回三个点，第二页返回空结束
    raw_client.scroll.side_effect = [
        ([orphan, empty_item, normal], "next-page"),
        ([], None),
    ]
    raw_client.delete.return_value = SimpleNamespace(status=SimpleNamespace(value="completed"))
    client._client = raw_client

    deleted = await client.delete_orphan_points(batch_size=256)

    assert deleted == 2
    # 断言 delete 收到的 id 只有两个孤立点，不含 normal-1
    delete_calls = raw_client.delete.call_args_list
    deleted_ids = []
    for call in delete_calls:
        selector = call.kwargs.get("points_selector")
        deleted_ids.extend(str(p) for p in getattr(selector, "points", []))
    assert set(deleted_ids) == {"orphan-1", "orphan-2"}


@pytest.mark.anyio
async def test_qdrant_delete_by_ids_uses_requested_count_for_completed_operation() -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    raw_client.delete.return_value = SimpleNamespace(status=SimpleNamespace(value="completed"))
    client._client = raw_client

    deleted = await client.delete_by_ids(["chunk-1", "chunk-2"])

    assert deleted == 2


@pytest.mark.anyio
async def test_qdrant_entity_delete_propagates_remote_failure() -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    raw_client.delete.side_effect = RuntimeError("qdrant unavailable")
    client._client = raw_client

    with pytest.raises(StorageUnavailableError, match="entity deletion failed"):
        await client.delete_entities_by_ids([{"kb_id": "kb-1", "name": "E", "type": "T"}])


@pytest.mark.anyio
async def test_qdrant_close_closes_cached_client() -> None:
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    client._client = raw_client

    await client.close()

    raw_client.close.assert_called_once_with()
    assert client._client is None


@pytest.mark.anyio
async def test_opensearch_enabled_but_remote_unavailable_raises() -> None:
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="rag-chunk-test", enabled=True)

    with pytest.raises(StorageUnavailableError):
        await client.index_chunks(
            [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text"}]
        )


@pytest.mark.anyio
async def test_opensearch_disabled_without_fallback_raises() -> None:
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="rag-chunk-test")

    with pytest.raises(StorageUnavailableError):
        await client.index_chunks(
            [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text"}]
        )


@pytest.mark.anyio
async def test_opensearch_skips_with_explicit_memory_fallback() -> None:
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="rag-chunk-test", allow_memory_fallback=True)

    count = await client.index_chunks(
        [{"chunk_id": "chunk-1", "content": "hello", "title": "t", "chunk_type": "text"}]
    )

    assert count == 0

@pytest.mark.anyio
async def test_qdrant_upsert_payload_includes_item_title() -> None:
    """Qdrant payload 必须带 item_title，供向量通道召回结果展示文档名。"""
    client = QdrantClient(enabled=True)
    raw_client = MagicMock()
    client._client = raw_client

    await client.upsert_chunks([{
        "chunk_id": "item-1-c0001-abc",
        "item_id": "item-1",
        "kb_id": "kb-1",
        "title": "1. 章节",
        "item_title": "权限模型设计文档",
        "content": "正文",
        "chunk_type": "title",
        "chunk_no": 1,
    }])

    upsert_kwargs = raw_client.upsert.call_args.kwargs
    point = upsert_kwargs["points"][0]
    assert point.payload["item_title"] == "权限模型设计文档"
