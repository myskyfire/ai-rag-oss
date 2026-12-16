from __future__ import annotations

from app.worker.sync.web_url_connector import (
    LinkPolicy,
    SyncItem,
    WebPage,
    WebUrlConnector,
    _PageTextExtractor,
)


def test_link_policy_defaults_are_conservative() -> None:
    policy = LinkPolicy.from_config(None)
    assert policy.follow_links is False
    assert policy.include_external is False
    assert policy.remove_bare_urls is True
    assert policy.url_in_metadata is True
    assert policy.max_depth == 2
    assert policy.max_pages == 50


def test_link_policy_from_config_parses_camel_case() -> None:
    config = {
        "linkPolicy": {
            "followLinks": "true",
            "maxDepth": 3,
            "maxPages": 10,
            "includeExternal": True,
            "includePaths": ["/docs/"],
            "excludePaths": "/login",
            "removeBareUrls": False,
        }
    }
    policy = LinkPolicy.from_config(config)
    assert policy.follow_links is True
    assert policy.max_depth == 3
    assert policy.max_pages == 10
    assert policy.include_external is True
    assert policy.include_paths == ("/docs/",)
    assert policy.exclude_paths == ("/login",)
    assert policy.remove_bare_urls is False


def test_link_policy_clamps_invalid_numbers() -> None:
    policy = LinkPolicy.from_config({"linkPolicy": {"maxDepth": 99, "maxPages": -5}})
    assert policy.max_depth == 5
    assert policy.max_pages == 1


def test_canonical_url_strips_tracking_and_fragment() -> None:
    canonical = WebUrlConnector.canonical_url(
        "https://Example.COM/docs/a?utm_source=x&b=2&a=1#section"
    )
    assert canonical == "https://example.com/docs/a?a=1&b=2"


def test_document_key_is_stable() -> None:
    k1 = WebUrlConnector.document_key("https://example.com/a?utm_source=x")
    k2 = WebUrlConnector.document_key("https://example.com/a")
    assert k1 == k2
    assert k1.startswith("url_")


def test_extractor_collects_links() -> None:
    parser = _PageTextExtractor()
    parser.feed('<html><title>T</title><body><a href="/a">A</a><a href="https://x.com/b">B</a></body></html>')
    assert "/a" in parser.links
    assert "https://x.com/b" in parser.links
    assert parser.title == "T"


def test_clean_body_removes_bare_urls_but_keeps_text() -> None:
    body = "参见 https://example.com/a 了解详情"
    assert WebUrlConnector._clean_body(body, True) == "参见  了解详情"
    assert WebUrlConnector._clean_body(body, False) == body


def test_to_sync_items_writes_source_url_to_metadata() -> None:
    connector = WebUrlConnector()
    page = WebPage(
        url="https://example.com/docs/a",
        canonical_url="https://example.com/docs/a",
        title="标题",
        body="正文",
    )
    items = connector.to_sync_items(page, kb_id=7, source_ref="url_fixed")
    assert len(items) == 1
    item = items[0]
    assert item.source_ref == "url_fixed"
    assert item.ext_attrs["metadata"]["sourceUrl"] == "https://example.com/docs/a"
    assert item.content_text == "正文"


def test_to_sync_items_can_omit_metadata() -> None:
    connector = WebUrlConnector(link_policy=LinkPolicy(url_in_metadata=False))
    page = WebPage(url="https://example.com/a", canonical_url="https://example.com/a", title="t", body="b")
    items = connector.to_sync_items(page, kb_id=1)
    assert "metadata" not in items[0].ext_attrs


def test_path_filter_respects_include_exclude() -> None:
    connector = WebUrlConnector(
        link_policy=LinkPolicy(follow_links=True, include_paths=("/docs/",), exclude_paths=("/admin",))
    )
    assert connector._path_allowed("https://example.com/docs/a", "example.com") is True
    assert connector._path_allowed("https://example.com/blog/a", "example.com") is False
    assert connector._path_allowed("https://example.com/docs/admin", "example.com") is False
    assert connector._path_allowed("https://other.com/docs/a", "example.com") is False
