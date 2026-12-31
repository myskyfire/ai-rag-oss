"""文档级 unchanged 跳过与 chunk 级增量 embedding 复用测试。"""

from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

from app.infra.storage import QdrantClient
from app.worker.ingest.ingest_dispatcher import IngestDispatcher
from app.worker.sync.sync_orchestrator import SyncOrchestrator


class 内存数据库:
    def __init__(self, dispositions):
        self.dispositions = list(dispositions)
        self.pending = []

    async def upsert_sync_item(self, item):
        return {
            "id": "item-1",
            "kb_id": item["kbId"],
            "source_type": item["sourceType"],
            "source_ref": item["sourceRef"],
            "source_url": item.get("sourceUrl", ""),
            "content_text": item["contentText"],
            "parse_mode": item.get("parseMode", "general"),
            "effective_version": "v-current",
            "sync_disposition": self.dispositions.pop(0),
        }

    async def push_pending_task(self, task):
        self.pending.append(task)


def _items(count):
    return [
        {
            "knowledgeType": "document", "kbId": "kb-1",
            "contentText": f"正文-{index}", "sourceType": "feishu",
            "sourceRef": f"doc-{index}",
        }
        for index in range(count)
    ]


@pytest.mark.anyio
async def test_unchanged文档跳过后续派生任务():
    database = 内存数据库(["created", "unchanged", "updated"])
    worker = SyncOrchestrator(database)
    result = await worker.run_sync({"task_code": "SYNC-inc", "payload": {"items": _items(3)}})

    assert result["unchangedCount"] == 1
    assert result["syncedCount"] == 3
    assert len(database.pending) == 8  # 2 个变动文档 × 4 个派生任务


@pytest.mark.anyio
async def test_force或全量同步时unchanged仍重建():
    for payload in ({"force": True}, {"syncScope": "full"}):
        database = 内存数据库(["unchanged"])
        worker = SyncOrchestrator(database)
        await worker.run_sync({"task_code": "SYNC-force", "payload": {**payload, "items": _items(1)}})
        assert len(database.pending) == 4


def _dispatcher(enabled=False):
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._settings = SimpleNamespace(
        pipeline=SimpleNamespace(enable_chunk_incremental=enabled)
    )
    dispatcher._qdrant_client = MagicMock()
    dispatcher._embedding_client = MagicMock()
    return dispatcher


def test_增量开关默认关闭且与版本链特殊路径互斥():
    dispatcher = _dispatcher(enabled=False)
    assert not dispatcher._should_use_chunk_incremental({}, "item-1", "", False, False)
    assert dispatcher._should_use_chunk_incremental(
        {"enableChunkIncremental": True}, "item-1", "", False, False
    )

    dispatcher = _dispatcher(enabled=True)
    assert dispatcher._should_use_chunk_incremental({}, "item-1", "", False, False)
    assert not dispatcher._should_use_chunk_incremental({}, None, "", False, False)
    assert not dispatcher._should_use_chunk_incremental({}, "item-1", "-v2", False, False)
    assert not dispatcher._should_use_chunk_incremental({}, "item-1", "", True, False)
    assert not dispatcher._should_use_chunk_incremental({}, "item-1", "", False, True)
    assert not dispatcher._should_use_chunk_incremental(
        {"fromChunks": True}, "item-1", "", False, False
    )
    assert not dispatcher._should_use_chunk_incremental(
        {"enableChunkIncremental": False}, "item-1", "", False, False
    )


def _runtime():
    return SimpleNamespace(
        embedding_model="emb-v1",
        effective_config_version="cfg-1",
        model_dump=lambda: {"embedding_model": "emb-v1"},
    )


def _chunk(chunk_id, text):
    chunk = {"chunk_id": chunk_id, "content": text, "section_title": "S1", "chunk_type": "text"}
    chunk["embedding_text_digest"] = IngestDispatcher._embedding_text_digest(chunk)
    return chunk


@pytest.mark.anyio
async def test_未变分块复用向量仅变化分块调用embedding():
    dispatcher = _dispatcher(enabled=True)
    keep = _chunk("c1", "原文一")
    changed = _chunk("c2", "原文二-已修改")
    baseline = {keep["embedding_text_digest"]: [0.1, 0.2]}
    dispatcher._qdrant_client.fetch_effective_vectors = AsyncMock(return_value=baseline)
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.3, 0.4]])

    total, dim, reused = await dispatcher._embed_chunks_with_incremental(
        [keep, changed], _runtime(), "TRACE-1", "item-1"
    )

    assert (total, dim, reused) == (2, 2, 1)
    assert keep["embedding"] == [0.1, 0.2]
    assert changed["embedding"] == [0.3, 0.4]
    dispatcher._embedding_client.embed.assert_awaited_once()
    args, _ = dispatcher._embedding_client.embed.call_args
    assert args[0] == ["S1\n原文二-已修改"]


@pytest.mark.anyio
async def test_基线缺失或维度不一致时整体回退全量embedding():
    dispatcher = _dispatcher(enabled=True)
    keep = _chunk("c1", "原文一")
    changed = _chunk("c2", "原文二")
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.1, 0.2, 0.3], [0.4, 0.5, 0.6]])

    dispatcher._qdrant_client.fetch_effective_vectors = AsyncMock(return_value={})
    total, dim, reused = await dispatcher._embed_chunks_with_incremental(
        [keep, changed], _runtime(), "TRACE-2", "item-1"
    )
    assert (total, dim, reused) == (2, 3, 0)
    assert dispatcher._embedding_client.embed.await_count == 1
    args, _ = dispatcher._embedding_client.embed.call_args
    assert len(args[0]) == 2

    dispatcher._embedding_client.embed.reset_mock()
    dispatcher._qdrant_client.fetch_effective_vectors = AsyncMock(
        return_value={keep["embedding_text_digest"]: [0.1, 0.2]}
    )
    total, dim, reused = await dispatcher._embed_chunks_with_incremental(
        [keep, changed], _runtime(), "TRACE-3", "item-1"
    )
    assert (total, dim, reused) == (2, 3, 0)
    args, _ = dispatcher._embedding_client.embed.call_args
    assert len(args[0]) == 2


@pytest.mark.anyio
async def test_向量基线只取生效且模型指纹一致的文本块():
    store = QdrantClient.__new__(QdrantClient)
    store._memory_mode = False
    store.collection = "chunks"
    good = SimpleNamespace(
        vector=[0.1, 0.2],
        payload={
            "chunk_type": "text", "embedding_model": "emb-v1",
            "embedding_version": "cfg-1", "embedding_text_digest": "d-good",
        },
    )
    stale_version = SimpleNamespace(
        vector=[0.9, 0.9],
        payload={
            "chunk_type": "text", "embedding_model": "emb-v1",
            "embedding_version": "cfg-old", "embedding_text_digest": "d-old",
        },
    )
    no_digest = SimpleNamespace(
        vector=[0.8, 0.8],
        payload={"chunk_type": "text", "embedding_model": "emb-v1", "embedding_version": "cfg-1"},
    )
    image = SimpleNamespace(
        vector=[0.7, 0.7],
        payload={
            "chunk_type": "image", "embedding_model": "emb-v1",
            "embedding_version": "cfg-1", "embedding_text_digest": "d-img",
        },
    )
    client = MagicMock()
    client.scroll.return_value = ([good, stale_version, no_digest, image], None)
    store._client = client

    vectors = await store.fetch_effective_vectors("item-1", "emb-v1", "cfg-1")

    assert vectors == {"d-good": [0.1, 0.2]}
    _, kwargs = client.scroll.call_args
    assert kwargs["scroll_filter"].must_not
    assert kwargs["with_vectors"] is True
