"""文档身份测试：外部 ID 稳定、内容变化不改变身份。"""

import pytest
from unittest.mock import AsyncMock, MagicMock

from app.worker.sync.confluence_connector import ConfluenceConnector, ConfluencePage
from app.worker.sync.sync_orchestrator import SyncOrchestrator
from app.worker.sync.web_url_connector import WebPage, WebUrlConnector


class 内存数据库:
    def __init__(self):
        self.items = []
        self.pending = []

    async def upsert_sync_item(self, item):
        self.items.append(item)
        return {
            "id": "item-1",
            "kb_id": item["kbId"],
            "source_type": item["sourceType"],
            "source_ref": item["sourceRef"],
            "source_url": item.get("sourceUrl", ""),
            "content_text": item.get("contentText", ""),
            "parse_mode": "text",
            "effective_version": "v1",
            "sync_disposition": "created",
        }

    async def push_pending_task(self, task):
        self.pending.append(task)


def test_URL规范化应去掉追踪参数并保持稳定docKey():
    first = WebUrlConnector.canonical_url("https://Example.COM/a/b?utm_source=x&b=2&a=1#section")
    second = WebUrlConnector.canonical_url("https://example.com/a/b?a=1&b=2&fbclid=abc")

    assert first == second == "https://example.com/a/b?a=1&b=2"
    assert WebUrlConnector.document_key(first) == WebUrlConnector.document_key(second)


def test_Confluence页面ID应映射为稳定docKey():
    key = ConfluenceConnector.document_key(" 123456 ")
    assert key == "cf_123456"
    assert ConfluenceConnector.document_key("123456") == key


def test_连接器转换应把外部ID写入source_ref():
    page = ConfluencePage(page_id="7788", title="页面标题", body="正文", source_url="https://example/wiki/7788")
    item = ConfluenceConnector().to_sync_items(page, kb_id=1, source_ref="cf_7788")[0]
    assert item.source_ref == "cf_7788"

    web = WebPage(
        url="https://example.com/docs/1",
        canonical_url="https://example.com/docs/1",
        title="网页标题",
        body="正文",
    )
    url_item = WebUrlConnector().to_sync_items(web, kb_id=1)[0]
    assert url_item.source_ref == WebUrlConnector.document_key(web.canonical_url)


@pytest.mark.anyio
async def test_Confluence同步无内联items时应按pageId拉取并入库():
    database = 内存数据库()
    from app.worker.sync.base_connector import SyncItem

    adapter = AsyncMock()
    adapter.CAPABILITIES = frozenset({"syncable"})
    adapter.fetch_sync_items.return_value = [
        SyncItem(kb_id=1, item_title="Confluence 页面", content_text="正文",
                 source_type="confluence", source_ref="cf_7788",
                 source_url="https://example/wiki/7788")
    ]
    registry = MagicMock()
    registry.contains.return_value = True
    registry.get.return_value = adapter
    worker = SyncOrchestrator(database, connector_registry=registry)

    result = await worker.run_sync({
        "task_code": "SYNC-CF-1",
        "payload": {"sourceType": "confluence", "kbId": 1},
    })

    adapter.fetch_sync_items.assert_awaited_once()
    assert result["syncedCount"] == 1
    assert database.items[0]["sourceRef"] == "cf_7788"


@pytest.mark.anyio
async def test_URL同步无内联items时应按规范化URL拉取并入库():
    database = 内存数据库()
    from app.worker.sync.base_connector import SyncItem

    adapter = AsyncMock()
    adapter.CAPABILITIES = frozenset({"syncable"})
    adapter.fetch_sync_items.return_value = [
        SyncItem(kb_id=1, item_title="网页", content_text="正文",
                 source_type="url_import",
                 source_ref=WebUrlConnector.document_key("https://example.com/docs/1"),
                 source_url="https://example.com/docs/1")
    ]
    registry = MagicMock()
    registry.contains.return_value = True
    registry.get.return_value = adapter
    worker = SyncOrchestrator(database, connector_registry=registry)

    result = await worker.run_sync({
        "task_code": "SYNC-URL-1",
        "payload": {"sourceType": "url_import", "kbId": 1},
    })

    adapter.fetch_sync_items.assert_awaited_once()
    assert result["syncedCount"] == 1
    assert database.items[0]["sourceRef"].startswith("url_")
