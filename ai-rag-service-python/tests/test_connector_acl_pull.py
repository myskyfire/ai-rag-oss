"""连接器 ACL 拉取单测：飞书 / Confluence 按官方 API 解析与映射。

用 httpx.MockTransport 模拟源端响应，不依赖真实网络与 aiohttp。
"""

import json

import httpx
import pytest

from app.worker.sync.adapters import ConfluenceConnectorAdapter, FeishuConnectorAdapter
from app.worker.sync.base_connector import (
    IDENTITY_GROUP,
    IDENTITY_USER,
    ConnectorAclError,
)
from app.worker.sync.confluence_connector import ConfluenceConnector
from app.worker.sync.feishu_connector import FeishuConnector


def _transport(handlers):
    """handlers: list[(method, path_substring, status, json_body)]，按顺序匹配。"""

    def handler(request: httpx.Request) -> httpx.Response:
        for method, path_part, status, body in handlers:
            if request.method == method and path_part in request.url.path:
                if callable(body):
                    return httpx.Response(status, json=body(request))
                return httpx.Response(status, json=body)
        return httpx.Response(404, json={"code": 1063005, "msg": "not mocked"})

    return httpx.MockTransport(handler)


# ── 飞书 ────────────────────────────────────────────────────────────────


def _feishu_handlers(members, public, members_status=200, public_status=200):
    return [
        ("POST", "/auth/v3/tenant_access_token/internal", 200,
         {"code": 0, "tenant_access_token": "t-test"}),
        ("GET", "/drive/v1/permissions/doc_1/members", members_status, members),
        ("GET", "/drive/v1/permissions/doc_1/public", public_status, public),
    ]


@pytest.mark.anyio
async def test_飞书_关闭链接分享时按协作者生成restricted白名单():
    members = {"code": 0, "data": {"items": [
        {"member_type": "openid", "member_id": "ou_u1", "perm": "view", "type": "user", "name": "张三"},
        {"member_type": "openid", "member_id": "ou_u2", "perm": "edit", "type": "user"},
        {"member_type": "openchat", "member_id": "oc_g1", "perm": "view", "type": "chat"},
        {"member_type": "opendepartmentid", "member_id": "od_d1", "perm": "view", "type": "department"},
    ]}}
    public = {"code": 0, "data": {"permission_public": {"link_share_entity": "closed"}}}
    connector = FeishuConnector(app_id="cli", app_secret="sec",
                                transport=_transport(_feishu_handlers(members, public)))
    acl = await connector.fetch_acl("doc_1")
    assert acl.mode == "restricted"
    assert acl.allow_users == ["ou_u1", "ou_u2"]
    assert acl.allow_groups == ["oc_g1", "od_d1"]


@pytest.mark.anyio
async def test_飞书_公开链接分享映射public_组织内映射inherit():
    members = {"code": 0, "data": {"items": []}}
    public_anyone = {"code": 0, "data": {"permission_public": {"link_share_entity": "anyone_readable"}}}
    public_tenant = {"code": 0, "data": {"permission_public": {"link_share_entity": "tenant_readable"}}}

    c1 = FeishuConnector(app_id="a", app_secret="b",
                         transport=_transport(_feishu_handlers(members, public_anyone)))
    assert (await c1.fetch_acl("doc_1")).mode == "public"

    c2 = FeishuConnector(app_id="a", app_secret="b",
                         transport=_transport(_feishu_handlers(members, public_tenant)))
    assert (await c2.fetch_acl("doc_1")).mode == "inherit"


@pytest.mark.anyio
async def test_飞书_链接设置为closed且无协作者时保持restricted_fail_closed():
    members = {"code": 0, "data": {"items": []}}
    public = {"code": 0, "data": {"permission_public": {"link_share_entity": "closed"}}}
    connector = FeishuConnector(app_id="a", app_secret="b",
                                transport=_transport(_feishu_handlers(members, public)))
    acl = await connector.fetch_acl("doc_1")
    assert acl.mode == "restricted"
    assert acl.allow_users == [] and acl.allow_groups == []


@pytest.mark.anyio
async def test_飞书_请求参数按官方要求带type与fields():
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        if "tenant_access_token" in request.url.path:
            return httpx.Response(200, json={"code": 0, "tenant_access_token": "t"})
        if "/members" in request.url.path:
            return httpx.Response(200, json={"code": 0, "data": {"items": []}})
        return httpx.Response(200, json={"code": 0, "data": {
            "permission_public": {"link_share_entity": "closed"}}})

    connector = FeishuConnector(app_id="a", app_secret="b",
                                transport=httpx.MockTransport(handler))
    await connector.fetch_acl("doc_1", doc_type="wiki")
    member_req = [r for r in seen if "/members" in r.url.path][0]
    assert member_req.url.params["type"] == "wiki"
    assert member_req.url.params["fields"] == "name,type"
    public_req = [r for r in seen if "/public" in r.url.path][0]
    assert public_req.url.params["type"] == "wiki"
    assert member_req.headers["Authorization"] == "Bearer t"


@pytest.mark.anyio
async def test_飞书_权限接口错误码必须抛ConnectorAclError而不是静默inherit():
    denied = {"code": 1063002, "msg": "Permission denied"}
    public = {"code": 0, "data": {"permission_public": {"link_share_entity": "closed"}}}
    connector = FeishuConnector(app_id="a", app_secret="b",
                                transport=_transport(_feishu_handlers(denied, public, 403, 200)))
    with pytest.raises(ConnectorAclError) as exc_info:
        await connector.fetch_acl("doc_1")
    assert exc_info.value.source_type == "feishu"
    assert "1063002" in exc_info.value.reason


@pytest.mark.anyio
async def test_飞书_权限设置接口非JSON也必须失败():
    def handler(request: httpx.Request) -> httpx.Response:
        if "tenant_access_token" in request.url.path:
            return httpx.Response(200, json={"code": 0, "tenant_access_token": "t"})
        if "/members" in request.url.path:
            return httpx.Response(200, json={"code": 0, "data": {"items": []}})
        return httpx.Response(502, text="<html>bad gateway</html>",
                              headers={"content-type": "text/html"})

    connector = FeishuConnector(app_id="a", app_secret="b",
                                transport=httpx.MockTransport(handler))
    with pytest.raises(ConnectorAclError):
        await connector.fetch_acl("doc_1")


def test_飞书_协作者类型映射与缺失type时的推断():
    members = [
        {"member_id": "ou_1", "type": "user", "name": "张三"},
        {"member_id": "ou_1", "type": "user", "name": "张三重复"},
        {"member_id": "oc_1", "type": "chat"},
        {"member_id": "ou_2", "member_type": "openid"},          # 字段权限不足未返回 type
        {"member_id": "oc_2", "member_type": "openchat"},
        {"member_id": "weird_x", "type": "wiki_space_member"},
        {"member_id": "unknown_x"},
        {"member_id": ""},
    ]
    public = {"link_share_entity": "closed"}
    acl = FeishuConnector.build_acl(members, public)
    assert acl.allow_users == ["ou_1", "ou_2"]
    assert acl.allow_groups == ["oc_1", "oc_2", "weird_x"]

    identities = FeishuConnector.build_identities(members)
    kinds = {(i.identity_type, i.external_id) for i in identities}
    assert (IDENTITY_USER, "ou_1") in kinds
    assert (IDENTITY_GROUP, "oc_1") in kinds
    assert ("unknown", "unknown_x") not in kinds
    assert len([i for i in identities if i.external_id == "ou_1"]) == 1
    assert [i for i in identities if i.external_id == "ou_1"][0].display_name == "张三"


def test_飞书_链接分享设置缺失按受限处理():
    acl = FeishuConnector.build_acl([{"member_id": "ou_1", "type": "user"}], {})
    assert acl.mode == "restricted"
    assert acl.allow_users == ["ou_1"]


@pytest.mark.anyio
async def test_飞书适配器关闭ACL开关时回退inherit不请求权限接口():
    adapter = FeishuConnectorAdapter()
    adapter.config = {"docId": "doc_1", "aclPullEnabled": False, "credentialCipher": "x"}
    acl = await adapter.fetch_acl_or_config("doc_1")
    assert acl.mode == "inherit"

    adapter2 = FeishuConnectorAdapter()
    adapter2.config = {"docId": "doc_1", "aclPullEnabled": True, "credentialCipher": "x"}
    # 开关开启且凭据非法：必须走真实拉取路径并因解密失败抛错，而不是返回 inherit
    with pytest.raises(Exception):
        await adapter2.fetch_acl_or_config("doc_1")


# ── Confluence ──────────────────────────────────────────────────────────


def _confluence_connector(handler):
    return ConfluenceConnector(base_url="https://wiki.example.com", token="tok",
                               transport=httpx.MockTransport(handler))


@pytest.mark.anyio
async def test_Confluence_读限制解析用户与组并生成restricted():
    body = {
        "restrictions": {
            "read": {
                "operation": "read",
                "restrictions": {
                    "user": {"results": [
                        {"accountId": "acc-1", "displayName": "张三"},
                        {"userKey": "8a7b6c5d", "displayName": "李四"},
                    ], "start": 0, "limit": 200, "size": 2},
                    "group": {"results": [{"name": "confluence-users"}],
                              "start": 0, "limit": 200, "size": 1},
                },
            }
        }
    }
    connector = _confluence_connector(
        lambda req: httpx.Response(200, json=body))
    acl = await connector.fetch_acl("cf_123")
    assert acl.mode == "restricted"
    assert acl.allow_users == ["acc-1", "8a7b6c5d"]
    assert acl.allow_groups == ["confluence-users"]


@pytest.mark.anyio
async def test_Confluence_读限制为空时inherit():
    body = {"restrictions": {"read": {"operation": "read", "restrictions": {
        "user": {"results": [], "start": 0, "limit": 200, "size": 0},
        "group": {"results": [], "start": 0, "limit": 200, "size": 0},
    }}}}
    connector = _confluence_connector(lambda req: httpx.Response(200, json=body))
    assert (await connector.fetch_acl("cf_123")).mode == "inherit"


@pytest.mark.anyio
async def test_Confluence_relevant不可用时回落byOperation_read():
    seen: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        if "relevantViewRestrictions" in request.url.path:
            return httpx.Response(404, json={"message": "not found"})
        return httpx.Response(200, json={"operation": "read", "restrictions": {
            "user": {"results": [{"username": "alice"}], "start": 0, "size": 1},
            "group": {"results": [], "start": 0, "size": 0},
        }})

    connector = _confluence_connector(handler)
    acl = await connector.fetch_acl("cf_42")
    assert any("relevantViewRestrictions" in p for p in seen)
    assert any("byOperation/read" in p for p in seen)
    assert acl.mode == "restricted"
    assert acl.allow_users == ["alice"]


@pytest.mark.anyio
async def test_Confluence_读限制接口403必须抛ConnectorAclError():
    connector = _confluence_connector(
        lambda req: httpx.Response(403, json={"message": "forbidden"}))
    with pytest.raises(ConnectorAclError) as exc_info:
        await connector.fetch_acl("cf_7")
    assert exc_info.value.source_type == "confluence"


@pytest.mark.anyio
async def test_Confluence_读限制分页合并():
    page1 = {"restrictions": {"read": {"operation": "read", "restrictions": {
        "user": {"results": [{"accountId": "u1"}], "start": 0, "limit": 1, "size": 2},
        "group": {"results": [], "start": 0, "limit": 1, "size": 0},
    }}}}
    page2 = {"restrictions": {"read": {"operation": "read", "restrictions": {
        "user": {"results": [{"accountId": "u2"}], "start": 1, "limit": 1, "size": 2},
        "group": {"results": [], "start": 1, "limit": 1, "size": 0},
    }}}}

    def handler(request: httpx.Request) -> httpx.Response:
        start = int(request.url.params.get("start", "0"))
        return httpx.Response(200, json=page1 if start == 0 else page2)

    connector = _confluence_connector(handler)
    acl = await connector.fetch_acl("cf_9")
    assert acl.mode == "restricted"
    assert acl.allow_users == ["u1", "u2"]


def test_Confluence_身份映射包含用户与组的displayName():
    from app.worker.sync.confluence_connector import ConfluenceRestrictions

    restrictions = ConfluenceRestrictions(
        users=[{"accountId": "acc-1", "displayName": "张三", "email": "Zhang@Example.com"}],
        groups=[{"name": "dev-team"}],
    )
    identities = ConfluenceConnector.build_identities(restrictions)
    by_id = {i.external_id: i for i in identities}
    assert by_id["acc-1"].identity_type == IDENTITY_USER
    assert by_id["acc-1"].display_name == "张三"
    assert by_id["acc-1"].email == "zhang@example.com"
    assert by_id["dev-team"].identity_type == IDENTITY_GROUP


@pytest.mark.anyio
async def test_Confluence适配器关闭ACL开关时回退inherit():
    adapter = ConfluenceConnectorAdapter()
    adapter.config = {"pageId": "1", "aclPullEnabled": "false", "baseUrl": "https://x", "credentialCipher": "x"}
    assert (await adapter.fetch_acl_or_config("cf_1")).mode == "inherit"


@pytest.mark.anyio
async def test_适配器fetch_acl后collect_identities返回缓存身份():
    members = {"code": 0, "data": {"items": [
        {"member_id": "ou_1", "type": "user", "name": "张三"},
        {"member_id": "oc_1", "type": "chat"},
    ]}}
    public = {"code": 0, "data": {"permission_public": {"link_share_entity": "closed"}}}
    adapter = FeishuConnectorAdapter()
    adapter.config = {"docId": "doc_1"}
    from app.worker.sync import adapters as adapters_module

    connector = FeishuConnector(app_id="a", app_secret="b",
                                transport=_transport(_feishu_handlers(members, public)))
    original_decrypt = adapters_module.decrypt_credential_cipher
    adapters_module.decrypt_credential_cipher = lambda *a, **k: {"appId": "a", "appSecret": "b"}
    original_cls = FeishuConnector
    adapters_module_feishu = __import__("app.worker.sync.feishu_connector", fromlist=["FeishuConnector"])

    class _Patched(FeishuConnector):
        def __init__(self, app_id="", app_secret="", **kwargs):
            super().__init__(app_id, app_secret, transport=connector._transport)

    adapters_module_feishu.FeishuConnector = _Patched
    try:
        acl = await adapter.fetch_acl("doc_1")
        assert acl.mode == "restricted"
        identities = await adapter.collect_identities(["doc_1"])
        assert {i.external_id for i in identities} == {"ou_1", "oc_1"}
    finally:
        adapters_module.decrypt_credential_cipher = original_decrypt
        adapters_module_feishu.FeishuConnector = original_cls
