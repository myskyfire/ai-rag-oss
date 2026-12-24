"""团队归属（team_id）落库 / 下发 / 索引 payload 测试。

归属权威来源统一为「知识库所属团队（kb_knowledge_base.team_id）」：
- MySQL 内存模式：sync item/faq 无 teamId 时按 kbId 回查知识库归属，绝不默认猜 1；
- save_chunks 写 team_id 列；UPSERT_CHUNK_SQL 更新分支保留已有 team_id；
- Qdrant payload / OpenSearch mapping + _source / Milvus 白名单与数值过滤；
- ingest / reembed 解析 payload.teamId → item_meta.team_id → 知识库归属兜底。
"""

from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

from app.infra.milvus_client import MilvusClient, _translate_filter_clause
from app.infra.mysql_client import MySQLClient, UPSERT_CHUNK_SQL
from app.infra.storage import OpenSearchClient, QdrantClient
from app.worker.ingest.ingest_dispatcher import IngestDispatcher


@pytest.fixture(autouse=True)
def clean():
    MySQLClient.reset_memory_state()
    yield
    MySQLClient.reset_memory_state()


def memory_client() -> MySQLClient:
    return MySQLClient(host="localhost", port=3306, database="t", username="u", enabled=False)


# ---------- MySQL 内存模型 ----------

@pytest.mark.asyncio
async def test_同步条目无teamId时按知识库回查归属而不默认猜1():
    MySQLClient.register_memory_kb_team(7, 42)
    stored = await memory_client().upsert_sync_item(
        {"kbId": 7, "sourceType": "feishu", "sourceRef": "d1"}
    )
    assert stored["team_id"] == 42


@pytest.mark.asyncio
async def test_同步条目显式teamId优先于知识库归属():
    MySQLClient.register_memory_kb_team(7, 42)
    stored = await memory_client().upsert_sync_item(
        {"kbId": 7, "sourceType": "feishu", "sourceRef": "d1", "teamId": "99"}
    )
    assert stored["team_id"] == 99


@pytest.mark.asyncio
async def test_同步条目既无teamId知识库也未登记时归属为None():
    stored = await memory_client().upsert_sync_item(
        {"kbId": 7, "sourceType": "feishu", "sourceRef": "d1"}
    )
    assert stored["team_id"] is None


@pytest.mark.asyncio
async def test_同步FAQ按知识库回查团队归属():
    MySQLClient.register_memory_kb_team(8, 55)
    stored = await memory_client().upsert_sync_faq(
        {"kbId": 8, "question": "问", "answer": "答", "sourceType": "feishu", "sourceRef": "f1"}
    )
    assert stored["team_id"] == 55


@pytest.mark.asyncio
async def test_内存模式get_kb_team_id支持字符串kbId():
    MySQLClient.register_memory_kb_team(9, 77)
    db = memory_client()
    assert await db.get_kb_team_id("9") == 77
    assert await db.get_kb_team_id(9) == 77
    assert await db.get_kb_team_id(None) is None
    assert await db.get_kb_team_id("abc") is None
    assert await db.get_kb_team_id(999) is None


def test_UPSERT_CHUNK_SQL更新分支回填team_id且不覆盖已有值():
    assert "team_id = COALESCE(VALUES(team_id), team_id)" in UPSERT_CHUNK_SQL
    assert "INSERT INTO kb_item_chunk" in UPSERT_CHUNK_SQL


@pytest.mark.asyncio
async def test_save_chunks把team_id作为第4个参数落库():
    client = MySQLClient(host="127.0.0.1", port=3306, database="rag", username="root", enabled=True)
    cur = MagicMock()
    cur.execute = AsyncMock()
    cur.rowcount = 1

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

    await client.save_chunks([
        {"item_id": "i1", "kb_id": "7", "team_id": "42", "chunk_no": 1,
         "chunk_text": "正文", "chunk_id": "c1"},
        {"item_id": "i1", "kb_id": "7", "team_id": None, "chunk_no": 2,
         "chunk_text": "正文2", "chunk_id": "c2"},
    ])

    assert cur.execute.call_count == 2
    first_params = cur.execute.call_args_list[0].args[1]
    second_params = cur.execute.call_args_list[1].args[1]
    assert first_params[3] == 42
    assert second_params[3] is None


# ---------- Qdrant / OpenSearch / Milvus ----------

@pytest.mark.asyncio
async def test_Qdrant_payload带上team_id且缺省不写该键():
    client = QdrantClient(url="http://127.0.0.1:16333", collection="rag-chunk-test", vector_size=4, enabled=True)
    raw = MagicMock()
    raw.upsert.return_value = None
    client._client = raw

    await client.upsert_chunks([
        {"chunk_id": "c1", "content": "a", "team_id": 42, "embedding": [0.1, 0.2, 0.3, 0.4]},
        {"chunk_id": "c2", "content": "b", "embedding": [0.1, 0.2, 0.3, 0.4]},
    ])
    points = raw.upsert.call_args.kwargs["points"]
    assert points[0].payload["team_id"] == 42
    assert "team_id" not in points[1].payload


def test_OpenSearch索引mapping声明team_id为long():
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="test-chunk", enabled=True)
    raw = MagicMock()
    raw.indices.exists.return_value = False
    client._ensure_index_by_name(raw, "test-chunk-v1")

    create_kwargs = raw.indices.create.call_args.kwargs
    properties = create_kwargs["mappings"]["properties"]
    assert properties["team_id"] == {"type": "long"}


@pytest.mark.asyncio
async def test_OpenSearch写入_source包含team_id(monkeypatch):
    client = OpenSearchClient(host="127.0.0.1", port=19200, chunk_index="test-chunk", enabled=True)
    raw = MagicMock()
    raw.indices.exists.return_value = True
    client._client = raw

    captured = {}

    def fake_bulk(es_client, actions, **kwargs):
        captured["actions"] = actions
        return len(actions), []

    monkeypatch.setattr("app.infra.storage.bulk", fake_bulk)
    await client.index_chunks([
        {"chunk_id": "c1", "content": "正文", "team_id": 42},
        {"chunk_id": "c2", "content": "正文2"},
    ])

    sources = [a["_source"] for a in captured["actions"]]
    assert sources[0]["team_id"] == 42
    assert sources[1]["team_id"] is None


def test_Milvus数值型team_id过滤按数值字面量生成():
    assert _translate_filter_clause({"key": "team_id", "match": {"any": [10, 20]}}) == "team_id in [10,20]"
    # 字符串型字段仍按带引号字面量生成
    assert _translate_filter_clause({"key": "kb_id", "match": {"any": ["1", "2"]}}) == 'kb_id in ["1","2"]'


@pytest.mark.asyncio
async def test_Milvus写入实体包含team_id动态字段(monkeypatch):
    client = MilvusClient(url="http://m:19530", collection="rag-chunk", vector_size=4, enabled=True)
    client._memory_mode = False
    client._initialized_collections.add("rag-chunk")

    captured = {}

    async def fake_post(path, body):
        captured["path"] = path
        captured["body"] = body
        return {"code": 0}

    monkeypatch.setattr(client, "_post", fake_post)

    await client.upsert_chunks([
        {"chunk_id": "c1", "kb_id": "1", "team_id": 42, "content": "hi",
         "embedding": [0.1, 0.2, 0.3, 0.4], "is_effective": 1},
        {"chunk_id": "c2", "kb_id": "1", "content": "hi2",
         "embedding": [0.1, 0.2, 0.3, 0.4], "is_effective": 1},
    ])

    entities = captured["body"]["data"]
    assert entities[0]["team_id"] == 42
    assert "team_id" not in entities[1]


# ---------- ingest / reembed 解析 ----------

def test_ingest解析teamId兼容整数与字符串且非法返回None():
    assert IngestDispatcher._parse_team_id(42) == 42
    assert IngestDispatcher._parse_team_id("42") == 42
    assert IngestDispatcher._parse_team_id(" 42 ") == 42
    assert IngestDispatcher._parse_team_id(None) is None
    assert IngestDispatcher._parse_team_id(True) is None
    assert IngestDispatcher._parse_team_id("") is None
    assert IngestDispatcher._parse_team_id("abc") is None
    assert IngestDispatcher._parse_team_id(4.2) is None


def _make_reembed_dispatcher():
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._graph_rag_enabled = False
    dispatcher._qdrant_client = MagicMock()
    dispatcher._qdrant_client.ensure_dimension = AsyncMock()
    dispatcher._qdrant_client.delete_by_item_id = AsyncMock()
    dispatcher._opensearch_client = MagicMock()
    dispatcher._opensearch_client.delete_by_item_id = AsyncMock()
    dispatcher._embedding_client = MagicMock()
    dispatcher._embedding_client.embed = AsyncMock(return_value=[[0.1, 0.2]])
    runtime_config = MagicMock()
    runtime_config.embedding_model = "m"
    runtime_config.effective_config_version = "v1"
    runtime_config.raw_extra = {}
    runtime_config.model_dump.return_value = {}
    dispatcher._resolve_runtime_config = MagicMock(return_value=runtime_config)
    captured = {}

    async def fake_dual_write(batch, item_id, kb_id, task_code, mysql_client, version_suffix=""):
        captured["batch"] = batch
        return SimpleNamespace(
            qdrant_chunk_ids=[c["chunk_id"] for c in batch],
            opensearch_chunk_ids=[c["chunk_id"] for c in batch],
            qdrant_degraded=False, opensearch_degraded=False,
        )

    dispatcher._protected_dual_write = AsyncMock(side_effect=fake_dual_write)
    return dispatcher, captured


@pytest.mark.asyncio
async def test_reembed优先使用payload的teamId():
    dispatcher, captured = _make_reembed_dispatcher()
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[
        {"chunk_no": 1, "chunk_type": "text", "section_title": "s", "chunk_text": "t", "version_no": 1}
    ])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "kb_id": "7"})
    mysql_client.save_chunks = AsyncMock(return_value=1)
    mysql_client.update_task_progress = AsyncMock(return_value=True)

    await dispatcher._reembed_from_chunks(
        {"task_code": "r1", "task_type": "reembed",
         "payload": {"itemId": "1", "kbId": "7", "teamId": 42}},
        mysql_client,
    )
    assert captured["batch"][0]["team_id"] == 42


@pytest.mark.asyncio
async def test_reembed缺失payload时用item元数据team_id():
    dispatcher, captured = _make_reembed_dispatcher()
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[
        {"chunk_no": 1, "chunk_type": "text", "section_title": "s", "chunk_text": "t", "version_no": 1}
    ])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "kb_id": "7", "team_id": 55})
    mysql_client.save_chunks = AsyncMock(return_value=1)
    mysql_client.update_task_progress = AsyncMock(return_value=True)

    await dispatcher._reembed_from_chunks(
        {"task_code": "r2", "task_type": "reembed", "payload": {"itemId": "1", "kbId": "7"}},
        mysql_client,
    )
    assert captured["batch"][0]["team_id"] == 55


@pytest.mark.asyncio
async def test_reembed分片行自带team_id优先于解析值():
    dispatcher, captured = _make_reembed_dispatcher()
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[
        {"chunk_no": 1, "chunk_type": "text", "section_title": "s", "chunk_text": "t",
         "version_no": 1, "team_id": 88}
    ])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "kb_id": "7"})
    mysql_client.save_chunks = AsyncMock(return_value=1)
    mysql_client.update_task_progress = AsyncMock(return_value=True)

    await dispatcher._reembed_from_chunks(
        {"task_code": "r3", "task_type": "reembed",
         "payload": {"itemId": "1", "kbId": "7", "teamId": 42}},
        mysql_client,
    )
    assert captured["batch"][0]["team_id"] == 88


@pytest.mark.asyncio
async def test_reembed均缺失时按知识库回查团队归属():
    dispatcher, captured = _make_reembed_dispatcher()
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[
        {"chunk_no": 1, "chunk_type": "text", "section_title": "s", "chunk_text": "t", "version_no": 1}
    ])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "kb_id": "7"})
    mysql_client.get_kb_team_id = AsyncMock(return_value=123)
    mysql_client.save_chunks = AsyncMock(return_value=1)
    mysql_client.update_task_progress = AsyncMock(return_value=True)

    await dispatcher._reembed_from_chunks(
        {"task_code": "r4", "task_type": "reembed", "payload": {"itemId": "1", "kbId": "7"}},
        mysql_client,
    )
    mysql_client.get_kb_team_id.assert_awaited_once_with("7")
    assert captured["batch"][0]["team_id"] == 123


@pytest.mark.asyncio
async def test_reembed回查知识库无此方法或抛错时不阻断且不写归属():
    dispatcher, captured = _make_reembed_dispatcher()
    mysql_client = MagicMock()
    mysql_client.get_chunks = AsyncMock(return_value=[
        {"chunk_no": 1, "chunk_type": "text", "section_title": "s", "chunk_text": "t", "version_no": 1}
    ])
    mysql_client.get_item_metadata = AsyncMock(return_value={"title": "doc", "kb_id": "7"})
    mysql_client.get_kb_team_id = AsyncMock(side_effect=RuntimeError("db down"))
    mysql_client.save_chunks = AsyncMock(return_value=1)
    mysql_client.update_task_progress = AsyncMock(return_value=True)

    result = await dispatcher._reembed_from_chunks(
        {"task_code": "r5", "task_type": "reembed", "payload": {"itemId": "1", "kbId": "7"}},
        mysql_client,
    )
    assert result["chunks"] == 1
    assert "team_id" not in captured["batch"][0]


# ---------- SyncOrchestrator 下发 ----------

@pytest.mark.asyncio
async def test_sync跟进任务payload带上落库后的teamId():
    from app.worker.sync.sync_orchestrator import SyncOrchestrator

    database = MagicMock()
    database.pending = []

    async def upsert_item(item):
        return {
            "id": "item-1", "kb_id": item["kbId"], "team_id": 42,
            "source_type": item["sourceType"], "source_ref": item["sourceRef"],
            "source_url": "", "content_text": item["contentText"],
            "parse_mode": "text", "effective_version": "v1", "sync_disposition": "created",
        }

    async def push_task(task):
        database.pending.append(task)

    database.upsert_sync_item = AsyncMock(side_effect=upsert_item)
    database.push_pending_task = AsyncMock(side_effect=push_task)
    worker = SyncOrchestrator(database)

    await worker.run_sync({
        "task_code": "SYNC-team",
        "payload": {"items": [{
            "knowledgeType": "document", "kbId": "7", "itemTitle": "文档",
            "contentText": "正文", "sourceType": "feishu", "sourceRef": "doc-1",
        }]},
    })

    assert len(database.pending) == 4
    assert all(t["payload"]["teamId"] == 42 for t in database.pending)


@pytest.mark.asyncio
async def test_sync落库记录无team_id时不写入跟进payload字段():
    from app.worker.sync.sync_orchestrator import SyncOrchestrator

    database = MagicMock()
    database.pending = []

    async def upsert_item(item):
        return {
            "id": "item-1", "kb_id": item["kbId"], "team_id": None,
            "source_type": item["sourceType"], "source_ref": item["sourceRef"],
            "source_url": "", "content_text": item["contentText"],
            "parse_mode": "text", "effective_version": "v1", "sync_disposition": "created",
        }

    async def push_task(task):
        database.pending.append(task)

    database.upsert_sync_item = AsyncMock(side_effect=upsert_item)
    database.push_pending_task = AsyncMock(side_effect=push_task)
    worker = SyncOrchestrator(database)

    await worker.run_sync({
        "task_code": "SYNC-no-team",
        "payload": {"items": [{
            "knowledgeType": "document", "kbId": "7", "itemTitle": "文档",
            "contentText": "正文", "sourceType": "feishu", "sourceRef": "doc-2",
        }]},
    })

    assert database.pending
    assert all("teamId" not in t["payload"] for t in database.pending)


@pytest.mark.asyncio
async def test_重建索引跟进任务payload带上条目team_id():
    from app.worker.sync.sync_orchestrator import SyncOrchestrator

    database = MagicMock()
    database.pending = []

    database.get_sync_item = AsyncMock(return_value={
        "id": "item-9", "kb_id": "7", "team_id": 42, "source_type": "api_push",
        "source_ref": "original-source", "source_url": "", "content_text": "原始正文",
        "parse_mode": "markdown", "effective_version": "v-current",
    })
    database.get_item_metadata = AsyncMock(return_value={"object_key": "raw/item-9.md", "parse_mode": "html"})

    async def push_task(task):
        database.pending.append(task)

    database.push_pending_task = AsyncMock(side_effect=push_task)
    worker = SyncOrchestrator(database)

    await worker.run_reindex({
        "task_code": "REINDEX-9", "item_id": "item-9",
        "payload": {"reindexScope": "embed", "targetVersion": "v-next"},
    })

    assert len(database.pending) == 1
    assert database.pending[0]["payload"]["teamId"] == 42

