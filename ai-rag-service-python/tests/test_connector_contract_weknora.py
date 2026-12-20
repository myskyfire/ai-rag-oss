"""P2+ 契约对齐测试：SyncItem/SyncCursor 对齐 WeKnora FetchedItem/SyncCursor。

关键保证：新字段向后兼容——默认不输出，既有入库 dict 形状不变。
"""

from app.worker.sync.base_connector import Acl, Discovery, SyncCursor, SyncItem


def test_默认SyncItem不输出新增字段_保持向后兼容():
    payload = SyncItem(kb_id=1, source_ref="doc-1").to_payload()
    assert payload["sourceRef"] == "doc-1"
    assert payload["acl"]["mode"] == "inherit"
    for new_key in ("externalId", "updatedAt", "isDeleted", "contentType", "metadata"):
        assert new_key not in payload


def test_对齐WeKnora_FetchedItem关键字段():
    item = SyncItem(
        kb_id=1,
        source_ref="doc-1",
        external_id="feishu-doxcn123",
        updated_at="2026-12-18T10:00:00Z",
        created_at="2026-12-01T10:00:00Z",
        is_deleted=True,
        content_type="text/markdown",
        file_name="guide.md",
        metadata={"space_id": "spc1", "owner": "u1"},
        source_resource_id="fld-1",
        retry_on_failure=True,
        acl=Acl(mode="restricted", deny_users=["ext_u2"]),
    )
    p = item.to_payload()
    assert p["externalId"] == "feishu-doxcn123"
    assert p["updatedAt"] == "2026-12-18T10:00:00Z"
    assert p["createdAt"] == "2026-12-01T10:00:00Z"
    assert p["isDeleted"] is True
    assert p["contentType"] == "text/markdown"
    assert p["fileName"] == "guide.md"
    assert p["metadata"]["space_id"] == "spc1"
    assert p["sourceResourceId"] == "fld-1"
    assert p["retryOnFailure"] is True
    assert p["acl"]["denyUsers"] == ["ext_u2"]


def test_结构化游标往返():
    cursor = SyncCursor(
        last_sync_time="2026-12-18T10:00:00Z",
        connector_cursor={"page_token": "p2", "node_fp": {"n1": "h1"}},
        last_schema_hash="abc123",
    )
    p = cursor.to_payload()
    restored = SyncCursor.from_payload(p)
    assert restored is not None
    assert restored.last_sync_time == "2026-12-18T10:00:00Z"
    assert restored.connector_cursor["page_token"] == "p2"
    assert restored.last_schema_hash == "abc123"


def test_结构化游标兼容旧裸dict():
    restored = SyncCursor.from_payload({"last_sync_time": "2026-12-01T00:00:00Z", "connectorCursor": {"off": 5}})
    assert restored is not None
    assert restored.last_sync_time == "2026-12-01T00:00:00Z"
    assert restored.connector_cursor["off"] == 5
    assert SyncCursor.from_payload(None) is None


def test_Discovery可承载结构化游标():
    d = Discovery(refs=["a"], current_refs=["a"], next_cursor=SyncCursor(last_sync_time="t1"))
    assert isinstance(d.next_cursor, SyncCursor)
    assert d.next_cursor.last_sync_time == "t1"
