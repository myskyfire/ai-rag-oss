"""P3 ACL 落库测试：upsert_sync_item 把 acl 规范写入 acl_json。

内存模式验证 normalize 行为；真实 SQL 参数由 _normalize_sync_item + acl_json 列保证。
"""

import pytest

from app.infra.mysql_client import MySQLClient


@pytest.fixture(autouse=True)
def clean():
    MySQLClient.reset_memory_state()
    yield
    MySQLClient.reset_memory_state()


def client() -> MySQLClient:
    return MySQLClient(host="localhost", port=3306, database="t", username="u", enabled=False)


@pytest.mark.asyncio
async def test_无ACL时默认inherit():
    db = client()
    stored = await db.upsert_sync_item({"kbId": 1, "sourceType": "feishu", "sourceRef": "d1"})
    assert stored["acl_json"]["mode"] == "inherit"
    assert stored["acl_json"]["allowUsers"] == []


@pytest.mark.asyncio
async def test_受限ACL写入全部名单():
    db = client()
    stored = await db.upsert_sync_item({
        "kbId": 1, "sourceType": "feishu", "sourceRef": "d2",
        "acl": {
            "mode": "restricted",
            "allowUsers": ["ext_u1", "ext_u2"],
            "denyUsers": ["ext_u3"],
            "allowGroups": ["ext_g1"],
            "denyGroups": [],
        },
    })
    acl = stored["acl_json"]
    assert acl["mode"] == "restricted"
    assert acl["allowUsers"] == ["ext_u1", "ext_u2"]
    assert acl["denyUsers"] == ["ext_u3"]
    assert acl["allowGroups"] == ["ext_g1"]


@pytest.mark.asyncio
async def test_非法mode回落inherit不failopen():
    db = client()
    stored = await db.upsert_sync_item({
        "kbId": 1, "sourceType": "feishu", "sourceRef": "d3",
        "acl": {"mode": "open", "allowUsers": ["x"]},
    })
    assert stored["acl_json"]["mode"] == "inherit"


def test_acl变更检测():
    inherit = {"mode": "inherit", "allowUsers": [], "denyUsers": [], "allowGroups": [], "denyGroups": []}
    restricted = {**inherit, "mode": "restricted", "allowUsers": ["u1"]}
    assert MySQLClient._acl_changed(None, inherit) is False
    assert MySQLClient._acl_changed(None, restricted) is True
    assert MySQLClient._acl_changed('{"mode":"inherit"}', inherit) is False
    assert MySQLClient._acl_changed('{"mode":"restricted"}', inherit) is True
    assert MySQLClient._acl_changed(inherit, restricted) is True
