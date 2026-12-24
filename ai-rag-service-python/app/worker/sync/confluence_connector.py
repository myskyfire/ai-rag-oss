"""Confluence 数据源连接器。

外部页面 ID（pageId）就是文档身份：页面标题变化不应产生新文档，
因此 source_ref 固定为 ``cf_<pageId>``，正文变化走版本更新。

ACL 拉取（按 Atlassian 官方 REST API）：
- 优先 GET /rest/api/content/{id}/restriction/relevantViewRestrictions
  （返回直接 + 继承的视图限制，规避 Server/DC 子页继承父页限制时 byOperation 返回空的问题）；
- 该接口在部分版本不可用（404/405）时回落到 GET /rest/api/content/{id}/restriction/byOperation/read；
- 读限制 user/group 均为空 → inherit（无限制）；任一非空 → restricted + 白名单。
任何失败都抛 ConnectorAclError，不静默降级为 inherit。
"""

import logging
import os
from dataclasses import dataclass
from html.parser import HTMLParser
from typing import Any

import httpx

from app.worker.sync.base_connector import (
    IDENTITY_GROUP,
    IDENTITY_USER,
    Acl,
    ConnectorAclError,
    SourceIdentity,
    SyncItem,
)

logger = logging.getLogger(__name__)

CONFLUENCE_BASE_URL = os.getenv("CONFLUENCE_BASE_URL", "")
_MAX_PAGES = 50
_PAGE_LIMIT = 100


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
class ConfluenceRestrictions:
    """页面读限制（已展开 user/group 名称与 ID，不含分页信息）。"""

    users: list[dict[str, Any]]
    groups: list[dict[str, Any]]


class ConfluenceConnector:
    """Confluence 连接器：Bearer token + REST API。"""

    def __init__(
        self,
        base_url: str = "",
        token: str = "",
        transport: httpx.AsyncBaseTransport | None = None,
        timeout: float = 15.0,
    ) -> None:
        self._base_url = (base_url or CONFLUENCE_BASE_URL).strip().rstrip("/")
        self._token = token.strip()
        # transport 仅用于测试注入 MockTransport，生产为 None（走真实网络）。
        self._transport = transport
        self._timeout = timeout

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

    def _new_client(self) -> httpx.AsyncClient:
        return httpx.AsyncClient(timeout=self._timeout, transport=self._transport)

    @property
    def _headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self._token}", "Accept": "application/json"}

    async def fetch_page(self, page_id: str) -> ConfluencePage:
        if not self.enabled:
            raise ValueError("Confluence baseUrl and token are required")
        url = f"{self._base_url}/rest/api/content/{page_id}"
        async with self._new_client() as client:
            resp = await client.get(
                url,
                headers=self._headers,
                params={"expand": "body.storage,space,_links"},
            )
            if resp.status_code != 200:
                raise RuntimeError(f"Confluence fetch failed with HTTP {resp.status_code}")
            data = resp.json()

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

    # ── 读限制拉取（ACL） ─────────────────────────────

    async def _get_restrictions_json(
        self,
        client: httpx.AsyncClient,
        path: str,
        limit: int | None = None,
        start: int | None = None,
    ) -> dict[str, Any]:
        params: dict[str, Any] = {}
        if limit is not None:
            params["limit"] = limit
        if start is not None:
            params["start"] = start
        resp = await client.get(f"{self._base_url}{path}", headers=self._headers, params=params)
        if resp.status_code != 200:
            raise _RestrictionsHttpError(resp.status_code, path)
        try:
            data = resp.json()
        except ValueError as exc:
            raise RuntimeError(f"Confluence 限制接口返回非 JSON: {path}") from exc
        if not isinstance(data, dict):
            raise RuntimeError(f"Confluence 限制接口返回格式异常: {path}")
        return data

    async def fetch_read_restrictions(self, page_id: str) -> ConfluenceRestrictions:
        """拉取页面的读限制（user/group 结果，已翻页合并）。

        优先 relevantViewRestrictions（含继承）；404/405 回落 byOperation/read。
        """
        if not self.enabled:
            raise ValueError("Confluence baseUrl and token are required")
        page_id = page_id[3:] if page_id.startswith("cf_") else page_id
        async with self._new_client() as client:
            try:
                return await self._collect_relevant_restrictions(client, page_id)
            except _RestrictionsHttpError as exc:
                if exc.status not in {404, 405}:
                    raise
                logger.info(
                    "【Confluence】relevantViewRestrictions 不可用(HTTP %s)，回落 byOperation/read | pageId=%s",
                    exc.status, page_id,
                )
                return await self._collect_by_operation_restrictions(client, page_id)

    async def _collect_relevant_restrictions(
        self,
        client: httpx.AsyncClient,
        page_id: str,
    ) -> ConfluenceRestrictions:
        """直接+继承的视图限制：按顶层 restrictions.read 解析，页内分页。

        该接口在官方文档中未明确 *_links.next 分页写法，这里按 user/group 两个容器
        各自的 {start, limit, size} 判定是否还有下一页，并同步翻页到两容器都取全。
        """
        users: list[dict[str, Any]] = []
        groups: list[dict[str, Any]] = []
        seen_users: set[str] = set()
        seen_groups: set[str] = set()
        start = 0
        for _ in range(_MAX_PAGES):
            data = await self._get_restrictions_json(
                client,
                f"/rest/api/content/{page_id}/restriction/relevantViewRestrictions",
                limit=_PAGE_LIMIT,
                start=start,
            )
            read_block = self._extract_read_block(data)
            user_container = read_block.get("user") or {}
            group_container = read_block.get("group") or {}
            page_users = self._as_list(user_container.get("results"))
            page_groups = self._as_list(group_container.get("results"))
            added = 0
            for user in page_users:
                key = self._user_external_id(user)
                if key and key not in seen_users:
                    seen_users.add(key)
                    users.append(user)
                    added += 1
            for group in page_groups:
                key = str(group.get("name") or "").strip()
                if key and key not in seen_groups:
                    seen_groups.add(key)
                    groups.append(group)
                    added += 1
            # 如果服务端忽略 start/limit 返回了完全相同的一页，直接结束避免空转
            if page_users or page_groups:
                if added == 0:
                    break

            user_more = self._has_more(user_container, page_users)
            group_more = self._has_more(group_container, page_groups)
            if not user_more and not group_more:
                break
            next_user = self._next_start(user_container, start, len(page_users)) if user_more else None
            next_group = self._next_start(group_container, start, len(page_groups)) if group_more else None
            candidates = [value for value in (next_user, next_group) if value is not None]
            next_start = min(candidates) if candidates else start + max(len(page_users), len(page_groups))
            if next_start <= start:
                break
            start = next_start
        return ConfluenceRestrictions(users=users, groups=groups)

    async def _collect_by_operation_restrictions(
        self,
        client: httpx.AsyncClient,
        page_id: str,
    ) -> ConfluenceRestrictions:
        """单操作 read 的显式限制；user/group 分别按 *_links.next 或 size 判翻页。"""
        users: list[dict[str, Any]] = []
        groups: list[dict[str, Any]] = []
        for kind, bucket in (("user", users), ("group", groups)):
            start = 0
            for _ in range(_MAX_PAGES):
                data = await self._get_restrictions_json(
                    client,
                    f"/rest/api/content/{page_id}/restriction/byOperation/read",
                    limit=_PAGE_LIMIT,
                    start=start,
                )
                restrictions = data.get("restrictions")
                if not isinstance(restrictions, dict):
                    restrictions = data
                # 响应可能是 {operation, restrictions:{user,group}} 或 {user,group} 两种形态
                inner = restrictions.get("restrictions")
                if isinstance(inner, dict):
                    restrictions = inner
                container = restrictions.get(kind) or {}
                batch = self._as_list(container.get("results"))
                before = len(bucket)
                existing_keys = {
                    (self._user_external_id(x) if kind == "user" else str(x.get("name") or "").strip())
                    for x in bucket
                }
                for item in batch:
                    key = self._user_external_id(item) if kind == "user" else str(item.get("name") or "").strip()
                    if key and key in existing_keys:
                        continue
                    if key:
                        existing_keys.add(key)
                    bucket.append(item)
                if len(bucket) == before and batch:
                    # 服务端忽略分页参数返回同一页，避免空转
                    break
                if not self._has_more(container, batch):
                    break
                start = self._next_start(container, start, len(batch))
                if start <= (int(container.get("start") or 0)):
                    # 防止服务端未推进 start 时死循环
                    start = int(container.get("start") or 0) + len(batch)
        return ConfluenceRestrictions(users=users, groups=groups)

    def _extract_read_block(self, data: dict[str, Any]) -> dict[str, Any]:
        """把不同版本的响应收敛为 {user: {...}, group: {...}}。"""
        restrictions = data.get("restrictions")
        if isinstance(restrictions, dict):
            read_block = restrictions.get("read")
            if isinstance(read_block, dict):
                inner = read_block.get("restrictions")
                if isinstance(inner, dict):
                    return inner
            # 顶层 restrictions 直接就是 {user,group}（部分版本）
            if "user" in restrictions or "group" in restrictions:
                return restrictions
        # 顶层直接是 {user, group}
        if "user" in data or "group" in data:
            return data
        return {}

    @staticmethod
    def _as_list(value: Any) -> list[dict[str, Any]]:
        if isinstance(value, list):
            return [item for item in value if isinstance(item, dict)]
        return []

    @staticmethod
    def _has_more(container: dict[str, Any], batch: list[dict[str, Any]]) -> bool:
        links = container.get("_links") or {}
        if isinstance(links, dict) and links.get("next"):
            return True
        if not batch:
            return False
        start = container.get("start")
        size = container.get("size")
        try:
            if start is not None and size is not None:
                return int(start) + len(batch) < int(size)
        except (TypeError, ValueError):
            return False
        return False

    @staticmethod
    def _next_start(container: dict[str, Any], default_start: int, batch_len: int) -> int:
        links = container.get("_links") or {}
        next_link = links.get("next") if isinstance(links, dict) else None
        if isinstance(next_link, str) and "start=" in next_link:
            try:
                query = next_link.split("start=", 1)[1]
                return int(query.split("&", 1)[0])
            except (ValueError, IndexError):
                pass
        start = container.get("start")
        try:
            return (int(start) if start is not None else default_start) + batch_len
        except (TypeError, ValueError):
            return default_start + batch_len

    @staticmethod
    def _user_external_id(user: dict[str, Any]) -> str:
        """Cloud 用 accountId；Server/DC 用 userKey 或 username。"""
        for key in ("accountId", "userKey", "username"):
            value = str(user.get(key) or "").strip()
            if value:
                return value
        return ""

    @classmethod
    def build_acl(cls, restrictions: ConfluenceRestrictions) -> Acl:
        """读限制 → Acl：user/group 都为空 = 无限制（inherit）；否则 restricted 白名单。"""
        allow_users: list[str] = []
        allow_groups: list[str] = []
        for user in restrictions.users:
            if not isinstance(user, dict):
                continue
            external_id = cls._user_external_id(user)
            if external_id and external_id not in allow_users:
                allow_users.append(external_id)
        for group in restrictions.groups:
            if not isinstance(group, dict):
                continue
            name = str(group.get("name") or "").strip()
            if name and name not in allow_groups:
                allow_groups.append(name)
        if not allow_users and not allow_groups:
            return Acl(mode="inherit")
        return Acl(mode="restricted", allow_users=allow_users, allow_groups=allow_groups)

    @classmethod
    def build_identities(cls, restrictions: ConfluenceRestrictions) -> list[SourceIdentity]:
        """读限制名单 → 源端身份（供 external_identity_map 核对/自动匹配）。"""
        identities: list[SourceIdentity] = []
        seen: set[tuple[str, str]] = set()
        for user in restrictions.users:
            if not isinstance(user, dict):
                continue
            external_id = cls._user_external_id(user)
            if not external_id or (IDENTITY_USER, external_id) in seen:
                continue
            seen.add((IDENTITY_USER, external_id))
            email = str(user.get("email") or "").strip()
            identities.append(
                SourceIdentity(
                    source_type="confluence",
                    identity_type=IDENTITY_USER,
                    external_id=external_id,
                    display_name=str(user.get("displayName") or user.get("publicName") or "").strip(),
                    email=email,
                )
            )
        for group in restrictions.groups:
            if not isinstance(group, dict):
                continue
            name = str(group.get("name") or "").strip()
            if not name or (IDENTITY_GROUP, name) in seen:
                continue
            seen.add((IDENTITY_GROUP, name))
            identities.append(
                SourceIdentity(
                    source_type="confluence",
                    identity_type=IDENTITY_GROUP,
                    external_id=name,
                )
            )
        return identities

    async def fetch_acl_and_identities(
        self,
        page_id: str,
    ) -> tuple[Acl, list[SourceIdentity]]:
        try:
            restrictions = await self.fetch_read_restrictions(page_id)
        except ConnectorAclError:
            raise
        except Exception as exc:  # noqa: BLE001
            raise ConnectorAclError("confluence", page_id, str(exc)) from exc
        return self.build_acl(restrictions), self.build_identities(restrictions)

    async def fetch_acl(self, page_id: str) -> Acl:
        acl, _ = await self.fetch_acl_and_identities(page_id)
        return acl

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


class _RestrictionsHttpError(RuntimeError):
    """限制接口返回非 200，承载状态码供回落判定。"""

    def __init__(self, status: int, path: str) -> None:
        self.status = status
        self.path = path
        super().__init__(f"Confluence restrictions HTTP {status}: {path}")
