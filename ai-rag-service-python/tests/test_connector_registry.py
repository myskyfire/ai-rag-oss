"""连接器注册表单测：内置注册、目录发现、异常隔离、未知类型抛错、大小写不敏感。"""

import pytest

from app.worker.sync.base_connector import (
    ACL,
    INCREMENTAL,
    SYNCABLE,
    Acl,
    BaseConnector,
    Discovery,
    SyncItem,
)
from app.worker.sync.connector_registry import ConnectorRegistry, UnknownConnectorError


class FakeFeishu(BaseConnector):
    SOURCE_TYPE = "feishu"
    CAPABILITIES = frozenset({SYNCABLE, INCREMENTAL, ACL})

    async def fetch(self, source_ref: str) -> SyncItem:
        return SyncItem(kb_id=1, source_type=self.SOURCE_TYPE, source_ref=source_ref)


class FakeUrl(BaseConnector):
    SOURCE_TYPE = "url_import"

    async def fetch(self, source_ref: str) -> SyncItem:
        return SyncItem(kb_id=1, source_type=self.SOURCE_TYPE, source_ref=source_ref)


def test_注册内置连接器且查询大小写不敏感():
    registry = ConnectorRegistry(builtins=[FakeFeishu(), FakeUrl()], extensions_dir="/nonexistent")
    assert registry.contains("feishu")
    assert registry.contains("FEISHU")
    assert registry.find("Feishu") is registry.find("feishu")
    assert set(registry.types()) == {"feishu", "url_import"}
    assert registry.describe()["feishu"].startswith("FakeFeishu")
    assert "(builtin)" in registry.describe()["feishu"]


def test_未知类型抛错而非静默跳过():
    registry = ConnectorRegistry(builtins=[FakeFeishu()], extensions_dir="/nonexistent")
    with pytest.raises(UnknownConnectorError):
        registry.get("not-exist")


def test_目录发现外部扩展(tmp_path):
    ext = tmp_path / "my_source.py"
    ext.write_text(
        "from app.worker.sync.base_connector import BaseConnector, SyncItem\n"
        "class MySource(BaseConnector):\n"
        "    SOURCE_TYPE = 'my_source'\n"
        "    async def fetch(self, source_ref):\n"
        "        return SyncItem(kb_id=1, source_ref=source_ref)\n",
        encoding="utf-8",
    )
    registry = ConnectorRegistry(builtins=[FakeFeishu()], extensions_dir=str(tmp_path))
    assert registry.contains("my_source")
    assert "(extension)" in registry.describe()["my_source"]


def test_坏扩展文件被隔离不影响其他连接器(tmp_path):
    (tmp_path / "broken.py").write_text("this is not valid python !!!", encoding="utf-8")
    (tmp_path / "good.py").write_text(
        "from app.worker.sync.base_connector import BaseConnector, SyncItem\n"
        "class Good(BaseConnector):\n"
        "    SOURCE_TYPE = 'good'\n"
        "    async def fetch(self, source_ref):\n"
        "        return SyncItem(kb_id=1, source_ref=source_ref)\n",
        encoding="utf-8",
    )
    registry = ConnectorRegistry(builtins=[FakeFeishu()], extensions_dir=str(tmp_path))
    assert registry.contains("good")
    assert not registry.contains("broken")


def test_同名扩展不覆盖内置(tmp_path):
    (tmp_path / "dup.py").write_text(
        "from app.worker.sync.base_connector import BaseConnector, SyncItem\n"
        "class DupFeishu(BaseConnector):\n"
        "    SOURCE_TYPE = 'feishu'\n"
        "    async def fetch(self, source_ref):\n"
        "        return SyncItem(kb_id=1, source_ref=source_ref)\n",
        encoding="utf-8",
    )
    registry = ConnectorRegistry(builtins=[FakeFeishu()], extensions_dir=str(tmp_path))
    assert "FakeFeishu" in registry.describe()["feishu"]


@pytest.mark.anyio
async def test_sync_item_to_payload_兼容旧键且带acl():
    item = SyncItem(
        kb_id=7,
        source_type="feishu",
        source_ref="doc-1",
        item_title="标题",
        acl=Acl(mode="restricted", allow_users=["u1"], deny_users=["u2"]),
        external_version="v9",
    )
    payload = item.to_payload()
    assert payload["kbId"] == 7
    assert payload["sourceRef"] == "doc-1"
    assert payload["externalVersion"] == "v9"
    assert payload["acl"]["mode"] == "restricted"
    assert payload["acl"]["allowUsers"] == ["u1"]


@pytest.mark.anyio
async def test_默认discover返回空且能力查询正确():
    connector = FakeFeishu()
    assert connector.has(ACL)
    assert connector.has(INCREMENTAL)
    assert not connector.has("delete_reconcile")
    discovery = await connector.discover()
    assert isinstance(discovery, Discovery)
    assert discovery.refs == []
