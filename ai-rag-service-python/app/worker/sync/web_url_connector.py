"""网页 URL 导入连接器。

URL 导入没有业务主键，使用规范化 URL（去 tracking 参数/锚点、统一大小写与排序）
的哈希作为 docKey。这样同一页面多次导入命中同一文档，而营销参数变化不会误建文档。

页面内超链接策略（业界共识：链接用于「受控发现」，不直接等于正文）：
- 默认单页导入、不跟随链接；是否递归由 LinkPolicy 显式开启。
- 跟随链接时用深度/页数/域名/路径白黑名单/去重约束范围，外链默认关闭。
- 正文清洗：裸 URL 可移除（默认移除，避免污染检索文本），有语义的锚文本保留。
- sourceURL 始终写入 ext_attrs.metadata 供引用溯源。
"""

import hashlib
import ipaddress
import logging
import re
import socket
from dataclasses import dataclass, field
from html.parser import HTMLParser
from urllib.parse import parse_qsl, urlencode, urljoin, urlsplit, urlunsplit

logger = logging.getLogger(__name__)

_TRACKING_PREFIXES = ("utm_",)
_TRACKING_KEYS = {"fbclid", "gclid", "gbraid", "wbraid", "spm", "from", "ref", "source"}
_MAX_BYTES = 2 * 1024 * 1024
_BARE_URL_RE = re.compile(r"https?://[^\s<>\"'\uFF09\uFF1B\u3011]+")


@dataclass
class LinkPolicy:
    """页面内超链接处理策略。默认值 = 最保守（单页、不跟随、移除裸 URL）。"""

    follow_links: bool = False
    max_depth: int = 2
    max_pages: int = 50
    include_external: bool = False
    include_paths: tuple[str, ...] = ()
    exclude_paths: tuple[str, ...] = ()
    remove_bare_urls: bool = True
    url_in_metadata: bool = True

    @classmethod
    def from_config(cls, config: dict | None) -> "LinkPolicy":
        """从数据源配置（camelCase）构建策略，容错缺失/异常值。"""
        config = config or {}
        link = config.get("linkPolicy") or {}

        def _as_bool(key: str, default: bool) -> bool:
            value = link.get(key, default)
            return value if isinstance(value, bool) else str(value).lower() in {"true", "1", "yes"}

        def _as_int(key: str, default: int, minimum: int, maximum: int) -> int:
            try:
                value = int(link.get(key, default))
            except (TypeError, ValueError):
                value = default
            return max(minimum, min(maximum, value))

        def _as_paths(key: str) -> tuple[str, ...]:
            value = link.get(key) or ()
            if isinstance(value, str):
                value = [value]
            return tuple(str(p) for p in value if str(p).strip())

        return cls(
            follow_links=_as_bool("followLinks", False),
            max_depth=_as_int("maxDepth", 2, 0, 5),
            max_pages=_as_int("maxPages", 50, 1, 500),
            include_external=_as_bool("includeExternal", False),
            include_paths=_as_paths("includePaths"),
            exclude_paths=_as_paths("excludePaths"),
            remove_bare_urls=_as_bool("removeBareUrls", True),
            url_in_metadata=_as_bool("urlInMetadata", True),
        )


class _PageTextExtractor(HTMLParser):
    _SKIP = {"script", "style", "noscript"}
    _BLOCK = {"p", "div", "br", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6"}

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []
        self.title_parts: list[str] = []
        self.links: list[str] = []
        self._in_title = False
        self._skip_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in self._SKIP:
            self._skip_depth += 1
        elif tag == "title":
            self._in_title = True
        elif tag in self._BLOCK:
            self.parts.append("\n")
        elif tag == "a" and not self._skip_depth:
            attrs_dict = dict(attrs)
            href = (attrs_dict.get("href") or "").strip()
            if href:
                self.links.append(href)

    def handle_endtag(self, tag: str) -> None:
        if tag in self._SKIP and self._skip_depth:
            self._skip_depth -= 1
        elif tag == "title":
            self._in_title = False

    def handle_data(self, data: str) -> None:
        text = data.strip()
        if not text or self._skip_depth:
            return
        if self._in_title:
            self.title_parts.append(text)
        else:
            self.parts.append(text)

    @property
    def title(self) -> str:
        return " ".join(self.title_parts)

    @property
    def body(self) -> str:
        lines = [line.strip() for line in "".join(self.parts).splitlines()]
        return "\n".join(line for line in lines if line)


@dataclass
class WebPage:
    url: str
    canonical_url: str
    title: str
    body: str
    links: list[str] = field(default_factory=list)


@dataclass
class SyncItem:
    kb_id: int
    source_type: str = "url_import"
    source_ref: str = ""
    source_url: str = ""
    item_title: str = ""
    content_text: str = ""
    knowledge_type: str = "document"
    parse_mode: str = "text"
    ext_attrs: dict = field(default_factory=dict)


class WebUrlConnector:
    """网页导入：规范化 URL → 稳定 docKey；SSRF 防护；可配置超链接策略。"""

    def __init__(self, allow_private_hosts: bool = False, link_policy: LinkPolicy | None = None) -> None:
        self._allow_private_hosts = allow_private_hosts
        self._link_policy = link_policy or LinkPolicy()

    @staticmethod
    def canonical_url(url: str) -> str:
        parts = urlsplit((url or "").strip())
        if parts.scheme.lower() not in {"http", "https"} or not parts.netloc:
            raise ValueError("url must be http/https")
        host = parts.hostname or ""
        port = f":{parts.port}" if parts.port and parts.port != (443 if parts.scheme == "https" else 80) else ""
        netloc = f"{host.lower()}{port}"
        query = sorted(
            (key, value)
            for key, value in parse_qsl(parts.query, keep_blank_values=True)
            if key.lower() not in _TRACKING_KEYS
            and not key.lower().startswith(_TRACKING_PREFIXES)
        )
        path = parts.path or "/"
        return urlunsplit((parts.scheme.lower(), netloc, path, urlencode(query), ""))

    @classmethod
    def document_key(cls, url: str) -> str:
        canonical = cls.canonical_url(url)
        digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]
        return f"url_{digest}"

    def _assert_public_host(self, url: str) -> None:
        if self._allow_private_hosts:
            return
        parts = urlsplit(url)
        host = (parts.hostname or "").lower()
        if not host or host in {"localhost"} or host.endswith((".local", ".internal")):
            raise ValueError("private or local hosts are not allowed for URL import")
        try:
            address = ipaddress.ip_address(host)
        except ValueError:
            try:
                resolved = socket.getaddrinfo(host, None, proto=socket.IPPROTO_TCP)
            except OSError as exc:
                raise ValueError("cannot resolve URL host") from exc
            addresses = [ipaddress.ip_address(entry[4][0]) for entry in resolved]
        else:
            addresses = [address]
        for item in addresses:
            if item.is_private or item.is_loopback or item.is_link_local or item.is_reserved:
                raise ValueError("private or local hosts are not allowed for URL import")

    def _path_allowed(self, url: str, seed_host: str) -> bool:
        policy = self._link_policy
        parts = urlsplit(url)
        host = (parts.hostname or "").lower()
        # 域名约束：默认只跟同域，外链需显式开启
        if host != seed_host and not policy.include_external:
            return False
        path = parts.path or "/"
        if policy.include_paths and not any(p in path for p in policy.include_paths):
            return False
        if policy.exclude_paths and any(p in path for p in policy.exclude_paths):
            return False
        return True

    async def _fetch_one(self, url: str) -> WebPage:
        import aiohttp

        self._assert_public_host(url)
        canonical = self.canonical_url(url)
        timeout = aiohttp.ClientTimeout(total=20)
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.get(canonical, allow_redirects=True) as resp:
                if resp.status != 200:
                    raise RuntimeError(f"URL import failed with HTTP {resp.status}")
                content_type = resp.headers.get("Content-Type", "")
                if "html" not in content_type.lower() and "text/plain" not in content_type.lower():
                    raise ValueError("URL import only supports HTML or plain text")
                raw = await resp.read(_MAX_BYTES + 1)
                if len(raw) > _MAX_BYTES:
                    raise ValueError("URL import content exceeds 2MB limit")
                charset = resp.charset or "utf-8"
                text = raw.decode(charset, errors="replace")
                final_url = str(resp.url)

        if "text/plain" in content_type.lower():
            return WebPage(url=url, canonical_url=canonical, title=final_url, body=text.strip(), links=[])

        extractor = _PageTextExtractor()
        extractor.feed(text)
        body = extractor.body
        if not body:
            raise ValueError("URL produced no text content")
        return WebPage(
            url=url,
            canonical_url=self.canonical_url(final_url),
            title=extractor.title or final_url,
            body=body,
            links=extractor.links,
        )

    @staticmethod
    def _clean_body(body: str, remove_bare_urls: bool) -> str:
        if not remove_bare_urls:
            return body
        return _BARE_URL_RE.sub("", body).strip()

    async def fetch(self, url: str) -> WebPage:
        """抓取起始页；若开启跟随，受控抓取同域子页并把正文拼接起来。"""
        first = await self._fetch_one(url)
        policy = self._link_policy
        if not policy.follow_links:
            first.body = self._clean_body(first.body, policy.remove_bare_urls)
            return first

        seed_host = (urlsplit(first.canonical_url).hostname or "").lower()
        queue: list[tuple[WebPage, int]] = [(first, 0)]
        seen: set[str] = {first.canonical_url}
        collected: list[WebPage] = []

        while queue and len(collected) < policy.max_pages:
            page, depth = queue.pop(0)
            collected.append(page)
            if depth >= policy.max_depth:
                continue
            for href in page.links:
                if len(collected) + len(queue) >= policy.max_pages:
                    break
                child = urljoin(page.canonical_url, href)
                try:
                    child_canonical = self.canonical_url(child)
                except ValueError:
                    continue
                if child_canonical in seen or not self._path_allowed(child_canonical, seed_host):
                    continue
                seen.add(child_canonical)
                try:
                    child_page = await self._fetch_one(child_canonical)
                except (ValueError, RuntimeError) as exc:
                    logger.warning("【URL连接器】跳过子页抓取 | url=%s | reason=%s", child_canonical, str(exc)[:120])
                    continue
                queue.append((child_page, depth + 1))

        merged_title = first.title
        merged_body = "\n\n".join(
            self._clean_body(p.body, policy.remove_bare_urls) for p in collected if p.body
        )
        return WebPage(
            url=first.url,
            canonical_url=first.canonical_url,
            title=merged_title,
            body=merged_body,
            links=first.links,
        )

    def to_sync_items(self, page: WebPage, kb_id: int, source_ref: str | None = None) -> list[SyncItem]:
        key = source_ref or self.document_key(page.canonical_url)
        ext_attrs: dict = {"source": "url_import", "canonicalUrl": page.canonical_url}
        if self._link_policy.url_in_metadata:
            ext_attrs["metadata"] = {"sourceUrl": page.canonical_url, "sourceType": "url_import"}
        return [
            SyncItem(
                kb_id=kb_id,
                source_type="url_import",
                source_ref=key,
                source_url=page.canonical_url,
                item_title=page.title,
                content_text=self._clean_body(page.body, self._link_policy.remove_bare_urls),
                knowledge_type="document",
                parse_mode="text",
                ext_attrs=ext_attrs,
            )
        ]
