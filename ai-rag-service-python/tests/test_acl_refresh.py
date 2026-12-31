"""ACL 周期全量重拉编排链路单测。

覆盖：
- 重拉成功：新 ACL 快照覆盖旧快照；
- 失败 fail-closed：拉取异常时保留旧受限快照，不放宽为 inherit/public；
- 幂等重复执行：第二次拉到相同 ACL 记 unchanged，不重复写入；
- 非 ACL 能力 / 未注册连接器：直接跳过，不写库；
- 混合批次：成功条目更新，失败条目保留旧快照。

测试全部跑在 MySQL 内存降级模式（enabled=False），不连真实中间件。
"""

import pytest

from app.infra.mysql_client import MySQLClient
from app.worker.sync.base_connector import (
    ACL,
    SYNCABLE,
    Acl,
    BaseConnector,
    ConnectorAclError,
)
from app.worker.sync.connector_registry import ConnectorRegistry
from app.worker.sync.sync_orchestrator import SyncOrchestrator


class _FakeAclConnector(BaseConnector):
    """可注入返回 ACL 或异常的假连接器，记录被拉取的 source_ref。"""

    SOURCE_TYPE = "feishu"
    CAPABILITIES = frozenset({SYNCABLE, ACL})

    def __init__(self, acl: Acl | None = None, error: Exception | None = None) -> None:
        super().__init__()
        self._acl = acl
        self._error = error
        self.called_refs: list[str] = []

    async def fetch_sync_items(self, cursor: dict | None = None) -> list:
        return []

    async def fetch_acl(self, source_ref: str) -> Acl:
        self.called_refs.append(source_ref)
        if self._error is not None:
            raise self._error
        return self._acl or Acl(mode="inherit")


class _NonAclConnector(BaseConnector):
    """只声明同步能力、不声明 ACL 能力的连接器。"""

    SOURCE_TYPE = "feishu"
    CAPABILITIES = frozenset({SYNCABLE})

    async def fetch_sync_items(self, cursor: dict | None = None) -> list:
        return []


def _make_orchestrator(mysql_client: MySQLClient, connector: BaseConnector) -> SyncOrchestrator:
    registry = ConnectorRegistry(builtins=[connector])
    return SyncOrchestrator(mysql_client=mysql_client, connector_registry=registry)


async def _seed_item(client: MySQLClient, kb_id: int, ref: str, acl: Acl) -> None:
    await client.upsert_sync_item(
        {
            "kbId": kb_id,
            "sourceType": "feishu",
            "sourceRef": ref,
            "title": ref,
            "knowledgeType": "document",
            "acl": acl.to_payload(),
        }
    )


def _make_task(kb_id: int) -> dict:
    return {
        "task_code": "TASK_ACL_1",
        "task_type": "sync",
        "payload": {
            "sourceType": "feishu",
            "kbId": kb_id,
            "aclOnly": True,
            "sourceConfig": {"kbId": kb_id},
        },
    }


@pytest.mark.anyio
async def test_重拉成功应覆盖旧ACL快照():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    old = Acl(mode="restricted", allow_users=["old@example.com"])
    new = Acl(mode="restricted", allow_users=["new@example.com"])
    await _seed_item(client, 1001, "doc-1", old)

    connector = _FakeAclConnector(acl=new)
    orchestrator = _make_orchestrator(client, connector)

    summary = await orchestrator.run_acl_refresh(_make_task(1001))

    assert summary["operation"] == "acl_refresh"
    assert summary["totalItems"] == 1
    assert summary["refreshedCount"] == 1
    assert summary["unchangedCount"] == 0
    assert summary["failedCount"] == 0
    rows = await client.list_items_by_source(1001, "feishu")
    assert len(rows) == 1
    assert rows[0]["acl_json"]["mode"] == "restricted"
    assert rows[0]["acl_json"]["allowUsers"] == ["new@example.com"]


@pytest.mark.anyio
async def test_拉取失败应fail_closed保留旧快照不放宽权限():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    old = Acl(mode="restricted", allow_users=["old@example.com"])
    await _seed_item(client, 1001, "doc-1", old)

    error = ConnectorAclError("feishu", "doc-1", "权限接口 500")
    connector = _FakeAclConnector(error=error)
    orchestrator = _make_orchestrator(client, connector)

    summary = await orchestrator.run_acl_refresh(_make_task(1001))

    assert summary["failedCount"] == 1
    assert summary["refreshedCount"] == 0
    rows = await client.list_items_by_source(1001, "feishu")
    snapshot = rows[0]["acl_json"]
    # 旧受限名单与受限 mode 必须原样保留，不得回落 inherit/public（fail-open）。
    assert snapshot["mode"] == "restricted"
    assert snapshot["allowUsers"] == ["old@example.com"]


@pytest.mark.anyio
async def test_重复执行幂等第二次记unchanged不重复写入():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    old = Acl(mode="restricted", allow_users=["old@example.com"])
    new = Acl(mode="restricted", allow_users=["new@example.com"])
    await _seed_item(client, 1001, "doc-1", old)

    connector = _FakeAclConnector(acl=new)
    orchestrator = _make_orchestrator(client, connector)

    first = await orchestrator.run_acl_refresh(_make_task(1001))
    assert first["refreshedCount"] == 1

    second = await orchestrator.run_acl_refresh(_make_task(1001))
    assert second["refreshedCount"] == 0
    assert second["unchangedCount"] == 1
    assert second["failedCount"] == 0

    rows = await client.list_items_by_source(1001, "feishu")
    assert rows[0]["acl_json"]["allowUsers"] == ["new@example.com"]


@pytest.mark.anyio
async def test_非ACL能力连接器应跳过且不写库():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    await _seed_item(client, 1001, "doc-1", Acl(mode="inherit"))

    orchestrator = _make_orchestrator(client, _NonAclConnector())
    summary = await orchestrator.run_acl_refresh(_make_task(1001))

    assert summary["phase"] == "no_acl_capability"
    assert summary["totalItems"] == 0
    rows = await client.list_items_by_source(1001, "feishu")
    assert rows[0]["acl_json"]["mode"] == "inherit"


@pytest.mark.anyio
async def test_未注册连接器应跳过():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    orchestrator = SyncOrchestrator(mysql_client=client, connector_registry=ConnectorRegistry(builtins=[]))

    task = {
        "task_code": "TASK_ACL_UNKNOWN",
        "task_type": "sync",
        "payload": {"sourceType": "no_such", "kbId": 1001, "aclOnly": True},
    }
    summary = await orchestrator.run_acl_refresh(task)

    assert summary["phase"] == "unregistered"
    assert summary["totalItems"] == 0


@pytest.mark.anyio
async def test_混合批次成功更新失败保留旧快照():
    client = MySQLClient(host="", port=0, database="", username="", enabled=False)
    await _seed_item(client, 1001, "doc-ok", Acl(mode="restricted", allow_users=["old@x.com"]))
    await _seed_item(client, 1001, "doc-bad", Acl(mode="restricted", allow_users=["locked@x.com"]))

    class _MixedConnector(_FakeAclConnector):
        async def fetch_acl(self, source_ref: str) -> Acl:
            self.called_refs.append(source_ref)
            if source_ref == "doc-bad":
                raise ConnectorAclError("feishu", source_ref, "boom")
            return Acl(mode="restricted", allow_users=["fresh@x.com"])

    connector = _MixedConnector()
    orchestrator = _make_orchestrator(client, connector)

    summary = await orchestrator.run_acl_refresh(_make_task(1001))

    assert summary["refreshedCount"] == 1
    assert summary["failedCount"] == 1
    rows = {row["source_ref"]: row["acl_json"] for row in await client.list_items_by_source(1001, "feishu")}
    assert rows["doc-ok"]["allowUsers"] == ["fresh@x.com"]
    # 失败条目：旧受限快照原样保留。
    assert rows["doc-bad"]["mode"] == "restricted"
    assert rows["doc-bad"]["allowUsers"] == ["locked@x.com"]
