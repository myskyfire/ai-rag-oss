"""外部身份写入 external_identity_map 与自动匹配单测。

覆盖内存模式的自动匹配规则与"不覆盖人工映射"约束；DB 模式用 fake cursor 验证
排查/插入/更新 SQL 行为，避免依赖真实 MySQL。
"""

from unittest.mock import AsyncMock, MagicMock

import pytest

from app.infra.mysql_client import MySQLClient
from app.worker.sync.base_connector import SourceIdentity
from app.worker.sync.sync_orchestrator import SyncOrchestrator


@pytest.fixture(autouse=True)
def clean():
    MySQLClient.reset_memory_state()
    yield
    MySQLClient.reset_memory_state()


def client() -> MySQLClient:
    return MySQLClient(host="localhost", port=3306, database="t", username="u", enabled=False)


def _user(uid: int, email: str = "", mobile: str = "", status: str = "active") -> dict:
    return {"id": uid, "email": email, "mobile": mobile, "status": status}


@pytest.mark.asyncio
async def test_email唯一命中active用户自动匹配():
    MySQLClient._shared_sys_users.extend([_user(101, email="zhang@example.com"), _user(102, email="li@example.com")])
    db = client()
    stored = await db.upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "display_name": "张三", "email": "Zhang@Example.com",
    }])
    assert len(stored) == 1
    assert stored[0]["platform_id"] == 101
    assert stored[0]["auto_matched"] is True
    assert stored[0]["id"].isdigit()


@pytest.mark.asyncio
async def test_停用用户不参与自动匹配():
    MySQLClient._shared_sys_users.append(_user(101, email="zhang@example.com", status="inactive"))
    stored = await client().upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "email": "zhang@example.com",
    }])
    assert stored[0]["platform_id"] is None
    assert stored[0]["auto_matched"] is False


@pytest.mark.asyncio
async def test_email冲突时不匹配而改用唯一mobile():
    MySQLClient._shared_sys_users.extend([
        _user(101, email="dup@example.com"),
        _user(102, email="dup@example.com"),
        _user(103, mobile="13800000000"),
    ])
    stored = await client().upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "email": "dup@example.com", "mobile": "13800000000",
    }])
    assert stored[0]["platform_id"] == 103
    assert stored[0]["auto_matched"] is True


@pytest.mark.asyncio
async def test_未命中保持platform_id为NULL_fail_closed():
    stored = await client().upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_none",
        "email": "nobody@example.com",
    }])
    assert stored[0]["platform_id"] is None
    assert stored[0]["auto_matched"] is False


@pytest.mark.asyncio
async def test_group不自动匹配():
    MySQLClient._shared_sys_users.append(_user(101, email="zhang@example.com"))
    stored = await client().upsert_external_identities([{
        "source_type": "feishu", "identity_type": "group", "external_id": "oc_1",
        "display_name": "研发组",
    }])
    assert stored[0]["platform_id"] is None
    assert stored[0]["auto_matched"] is False


@pytest.mark.asyncio
async def test_人工映射不被后续同步覆盖():
    MySQLClient._shared_sys_users.append(_user(101, email="zhang@example.com"))
    db = client()
    await db.upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "display_name": "旧名", "email": "old@example.com",
    }])
    # 管理员在平台里手工改为 platform_id=999, auto_matched=0
    record = MySQLClient._shared_identity_records[("feishu", "user", "ou_1")]
    record["platform_id"] = 999
    record["auto_matched"] = False

    stored = await db.upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "display_name": "新名", "email": "zhang@example.com",
    }])
    assert stored[0]["platform_id"] == 999
    assert stored[0]["auto_matched"] is False
    assert stored[0]["display_name"] == "新名"
    assert len(MySQLClient._shared_identity_records) == 1


@pytest.mark.asyncio
async def test_重复同步幂等且唯一键不重复():
    db = client()
    record = {"source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
              "display_name": "张三"}
    first = await db.upsert_external_identities([record])
    second = await db.upsert_external_identities([record])
    assert first[0]["id"] == second[0]["id"]
    assert len(MySQLClient._shared_identity_records) == 1


@pytest.mark.asyncio
async def test_非法记录被忽略():
    stored = await client().upsert_external_identities([
        {"source_type": "", "identity_type": "user", "external_id": "x"},
        {"source_type": "feishu", "identity_type": "role", "external_id": "x"},
        {"source_type": "feishu", "identity_type": "user", "external_id": ""},
        "not-a-dict",
    ])
    assert stored == []


def test_SourceIdentity规范化与有效性():
    identity = SourceIdentity(source_type=" Feishu ", identity_type="USER", external_id=" ou_1 ",
                              display_name=" 张三 ", email=" Zhang@Example.com ")
    assert identity.source_type == "feishu"
    assert identity.identity_type == "user"
    assert identity.external_id == "ou_1"
    assert identity.email == "zhang@example.com"
    assert identity.valid is True
    assert SourceIdentity(source_type="feishu", external_id="").valid is False


class _DatabaseWithoutIdentity:
    def __init__(self):
        self.items = []

    async def upsert_sync_item(self, item):
        self.items.append(item)
        return {"id": "i1", "kb_id": 1, "source_type": item["sourceType"],
                "source_ref": item["sourceRef"], "source_url": "", "content_text": "",
                "parse_mode": "text", "effective_version": "v1", "sync_disposition": "created"}

    async def push_pending_task(self, task):
        return None


@pytest.mark.asyncio
async def test_编排器对未实现身份上报的连接器不报错():
    from app.worker.sync.base_connector import BaseConnector, SyncItem

    class _Plain(BaseConnector):
        SOURCE_TYPE = "plain"

        async def fetch(self, source_ref):
            return SyncItem(kb_id=1, source_type="plain", source_ref=source_ref,
                            content_text="x")

    database = _DatabaseWithoutIdentity()
    orchestrator = SyncOrchestrator(database)
    connector = _Plain()
    await orchestrator._report_identities(connector, ["r1"])
    # 无 upsert_external_identities 方法的数据库也不应抛错


@pytest.mark.asyncio
async def test_编排器在拉取后统一上报身份并写入映射表():
    from app.worker.sync.base_connector import BaseConnector, SyncItem

    class _WithIdentities(BaseConnector):
        SOURCE_TYPE = "my_source"

        async def discover(self, cursor=None):
            from app.worker.sync.base_connector import Discovery

            return Discovery(refs=["r1"])

        async def fetch(self, source_ref):
            return SyncItem(kb_id=1, source_type="my_source", source_ref=source_ref,
                            content_text="正文")

        async def collect_identities(self, source_refs=None):
            return [
                SourceIdentity(source_type="my_source", identity_type="user",
                               external_id="ext_u1", display_name="外部用户"),
                SourceIdentity(source_type="my_source", identity_type="user", external_id=""),
            ]

    registry = MagicMock()
    registry.contains.return_value = True
    registry.get.return_value = _WithIdentities()
    db = client()
    orchestrator = SyncOrchestrator(db, connector_registry=registry)
    await orchestrator.run_sync({
        "task_code": "SYNC-MY-1",
        "payload": {"sourceType": "my_source", "kbId": 1},
    })
    records = list(MySQLClient._shared_identity_records.values())
    assert len(records) == 1
    assert records[0]["external_id"] == "ext_u1"
    assert records[0]["source_type"] == "my_source"
    assert records[0]["display_name"] == "外部用户"


@pytest.mark.asyncio
async def test_身份上报异常不阻断文档同步():
    from app.worker.sync.base_connector import BaseConnector, SyncItem

    class _Exploding(BaseConnector):
        SOURCE_TYPE = "explode"

        async def discover(self, cursor=None):
            from app.worker.sync.base_connector import Discovery

            return Discovery(refs=["r1"])

        async def fetch(self, source_ref):
            return SyncItem(kb_id=1, source_type="explode", source_ref=source_ref,
                            content_text="正文")

        async def collect_identities(self, source_refs=None):
            raise RuntimeError("identity api down")

    registry = MagicMock()
    registry.contains.return_value = True
    registry.get.return_value = _Exploding()
    database = _DatabaseWithoutIdentity()
    orchestrator = SyncOrchestrator(database, connector_registry=registry)
    result = await orchestrator.run_sync({
        "task_code": "SYNC-EX-1",
        "payload": {"sourceType": "explode", "kbId": 1},
    })
    assert result["syncedCount"] == 1
    assert len(database.items) == 1


@pytest.mark.asyncio
async def test_DB模式已有记录不覆盖人工platform_id():
    client_db = MySQLClient(host="127.0.0.1", port=3306, database="rag", username="root", enabled=True)
    client_db._memory_mode = False
    cur = MagicMock()
    cur.fetchone = AsyncMock(return_value={
        "id": 5001, "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "platform_id": 999, "display_name": "旧名", "auto_matched": 0,
    })
    cur.fetchall = AsyncMock(return_value=[])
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
    client_db._pool = pool

    stored = await client_db.upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_1",
        "display_name": "新名", "email": "zhang@example.com",
    }])
    assert stored[0]["platform_id"] == 999
    assert stored[0]["auto_matched"] == 0
    # 只做 display_name/updated_at 更新，不碰 platform_id / auto_matched
    sqls = [call.args[0] for call in cur.execute.call_args_list]
    assert any("UPDATE external_identity_map SET display_name" in sql for sql in sqls)
    assert all("platform_id = %s" not in sql for sql in sqls)
    assert any("sys_user" not in sql for sql in sqls)


@pytest.mark.asyncio
async def test_DB模式新记录自动匹配并插入():
    client_db = MySQLClient(host="127.0.0.1", port=3306, database="rag", username="root", enabled=True)
    client_db._memory_mode = False
    cur = MagicMock()
    cur.fetchone = AsyncMock(return_value=None)
    cur.fetchall = AsyncMock(return_value=[{"id": 101}])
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
    client_db._pool = pool

    stored = await client_db.upsert_external_identities([{
        "source_type": "feishu", "identity_type": "user", "external_id": "ou_new",
        "display_name": "新用户", "email": "new@example.com",
    }])
    assert stored[0]["platform_id"] == 101
    assert stored[0]["auto_matched"] is True
    sqls = [call.args[0] for call in cur.execute.call_args_list]
    assert any("FROM sys_user" in sql for sql in sqls)
    assert any("INSERT INTO external_identity_map" in sql for sql in sqls)
