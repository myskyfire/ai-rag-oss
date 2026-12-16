"""Confluence 数据源连接器。

外部页面 ID（pageId）就是文档身份：页面标题变化不应产生新文档，
因此 source_ref 固定为 ``cf_<pageId>``，正文变化走版本更新。
"""

import logging
import os
from dataclasses import dataclass, field
from html.parser import HTMLParser

logger = logging.getLogger(__name__)

CONFLUENCE_BASE_URL = os.getenv("CONFLUENCE_BASE_URL", "")


class _TextExtractor(HTMLParser):
    """把 Confluence storage XHTML 收敛为纯文本，保留标题层级。"""

    _HEADINGS = {"h1", "h2", "h3", "h4", "h5", "h6"}
    _SKIP = {"script", "style"}

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []
        self._skip_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in self._SKIP:
            self._skip_depth += 1
        elif tag in self._HEADINGS:
            self.parts.append("\n\n# ")

    def handle_endtag(self, tag: str) -> None:
        if tag in self._SKIP and self._skip_depth:
            self._skip_depth -= 1
        elif tag in self._HEADINGS:
            self.parts.append("\n")

    def handle_data(self, data: str) -> None:
        if self._skip_depth == 0 and data.strip():
            self.parts.append(data.strip())

    def text(self) -> str:
        return "\n".join(part for part in self.parts if part.strip())


@dataclass
class ConfluencePage:
    page_id: str
    title: str
    body: str
    source_url: str = ""


@dataclass
class SyncItem:
    kb_id: int
    source_type: str = "confluence"
    source_ref: str = ""
    source_url: str = ""
    item_title: str = ""
    content_text: str = ""
    knowledge_type: str = "document"
    parse_mode: str = "text"
    ext_attrs: dict = field(default_factory=dict)


class ConfluenceConnector:
    """Confluence Cloud 连接器：Bearer token + REST API。"""

    def __init__(self, base_url: str = "", token: str = "") -> None:
        self._base_url = (base_url or CONFLUENCE_BASE_URL).strip().rstrip("/")
        self._token = token.strip()

    @property
    def enabled(self) -> bool:
        return bool(self._base_url and self._token)

    @staticmethod
    def document_key(page_id: str) -> str:
        """pageId 是外部系统给出的稳定 ID，直接作为 docKey 的命名空间化形式。"""
        value = (page_id or "").strip()
        if not value:
            raise ValueError("Confluence pageId is required")
        return f"cf_{value}"

    async def fetch_page(self, page_id: str) -> ConfluencePage:
        if not self.enabled:
            raise ValueError("Confluence baseUrl and token are required")
        import aiohttp

        url = f"{self._base_url}/rest/api/content/{page_id}"
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json"}
        async with aiohttp.ClientSession() as session:
            async with session.get(
                url,
                headers=headers,
                params={"expand": "body.storage,space,_links"},
            ) as resp:
                if resp.status != 200:
                    raise RuntimeError(f"Confluence fetch failed with HTTP {resp.status}")
                data = await resp.json()

        title = data.get("title") or page_id
        storage = (data.get("body") or {}).get("storage") or {}
        extractor = _TextExtractor()
        extractor.feed(storage.get("value") or "")
        body = extractor.text()
        if not body.strip():
            raise ValueError("Confluence page produced no text content")

        web_ui = (data.get("_links") or {}).get("webUI") or ""
        source_url = f"{self._base_url}{web_ui}" if web_ui.startswith("/") else self._base_url
        logger.info("【Confluence】页面拉取完成 | pageId=%s | title=%s | chars=%d", page_id, title, len(body))
        return ConfluencePage(page_id=page_id, title=title, body=body, source_url=source_url)

    def to_sync_items(
        self,
        page: ConfluencePage,
        kb_id: int,
        source_ref: str | None = None,
        source_url: str = "",
    ) -> list[SyncItem]:
        key = source_ref or self.document_key(page.page_id)
        return [
            SyncItem(
                kb_id=kb_id,
                source_type="confluence",
                source_ref=key,
                source_url=source_url or page.source_url,
                item_title=page.title,
                content_text=page.body,
                knowledge_type="document",
                parse_mode="text",
                ext_attrs={"source": "confluence", "pageId": page.page_id},
            )
        ]
