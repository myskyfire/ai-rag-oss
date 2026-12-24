"""飞书数据源连接器。

从飞书文档、知识库拉取内容，转换为统一的 SyncItem 格式交给入库流水线。

设计依据：
- RAG数据同步设计文档（飞书-Jira-外部系统）.md
- 飞书开放平台：https://open.feishu.cn/document

凭证来源（优先级）：
1. data_source 的 configJson.sourceConfig.appId/appSecret（任务级覆盖）
2. 环境变量 FEISHU_APP_ID / FEISHU_APP_SECRET（全局默认）

ACL 拉取（按官方开放平台 API）：
- 获取云文档协作者：GET /drive/v1/permissions/:token/members?type=...
- 获取云文档权限设置：GET /drive/v1/permissions/:token/public?type=...

权限接口失败必须让本次同步明确失败（ConnectorAclError），不得静默按 inherit 入库，
否则受限文档会对知识库范围内的所有用户可见。
"""

import logging
import os
from dataclasses import dataclass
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

# 飞书 API 基础路径（优先用环境变量，兜底默认值）
FEISHU_BASE_URL = os.getenv("FEISHU_BASE_URL", "https://open.feishu.cn/open-apis")

# 权限接口 type 参数取值（与 token 对应的资源类型）
DOC_TYPES = frozenset({"doc", "docx", "sheet", "file", "wiki", "bitable"})

# 协作者 type 字段中代表"组"的取值（其余 user 视为个人）
_GROUP_MEMBER_TYPES = frozenset({"chat", "department", "group", "wiki_space_member"})

# 链接分享设置取值映射
_PUBLIC_LINK_SHARE = frozenset({"anyone_readable", "anyone_editable"})
_INHERIT_LINK_SHARE = frozenset({
    "tenant_readable",
    "tenant_editable",
    "partner_tenant_readable",
    "partner_tenant_editable",
})

_MAX_PAGES = 50


@dataclass
class FeishuDocContent:
    """飞书文档解析结果。"""
    title: str
    body: str           # Markdown 纯文本
    blocks: list[dict]  # 原始 block 列表


class FeishuConnector:
    """飞书连接器：认证 + 文档拉取 + 格式转换 + 文档权限拉取。"""

    def __init__(
        self,
        app_id: str = "",
        app_secret: str = "",
        transport: httpx.AsyncBaseTransport | None = None,
        timeout: float = 15.0,
    ) -> None:
        self._app_id = app_id
        self._app_secret = app_secret
        self._token: str | None = None
        # transport 仅用于测试注入 MockTransport，生产为 None（走真实网络）。
        self._transport = transport
        self._timeout = timeout

    @property
    def enabled(self) -> bool:
        return bool(self._app_id and self._app_secret)

    def _new_client(self) -> httpx.AsyncClient:
        return httpx.AsyncClient(timeout=self._timeout, transport=self._transport)

    # ── 认证 ──────────────────────────────────────────

    async def _get_token(self) -> str:
        if self._token:
            return self._token
        url = f"{FEISHU_BASE_URL}/auth/v3/tenant_access_token/internal"
        body = {"app_id": self._app_id, "app_secret": self._app_secret}
        try:
            async with self._new_client() as client:
                resp = await client.post(url, json=body)
                data = resp.json()
        except Exception as exc:  # noqa: BLE001 - 统一收敛为认证失败，不泄底层细节
            raise RuntimeError("飞书 token 获取失败") from exc
        if not isinstance(data, dict) or data.get("code") != 0:
            code = data.get("code") if isinstance(data, dict) else None
            msg = data.get("msg") if isinstance(data, dict) else None
            raise RuntimeError(f"飞书 token 获取失败: code={code} msg={msg}")
        token = data.get("tenant_access_token")
        if not token:
            raise RuntimeError("飞书 token 获取失败: 响应缺少 tenant_access_token")
        self._token = token
        logger.info("飞书 tenant_access_token 获取成功")
        return self._token

    async def _api_get(
        self,
        client: httpx.AsyncClient,
        path: str,
        params: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """发起 GET 请求并校验飞书统一响应体（code==0 才算成功）。"""
        token = await self._get_token()
        url = f"{FEISHU_BASE_URL}{path}"
        headers = {
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json; charset=utf-8",
        }
        try:
            resp = await client.get(url, headers=headers, params=params)
        except Exception as exc:  # noqa: BLE001
            raise RuntimeError(f"飞书接口请求异常: {type(exc).__name__}") from exc
        try:
            payload = resp.json()
        except ValueError as exc:
            raise RuntimeError(f"飞书接口返回非 JSON 响应: HTTP {resp.status_code}") from exc
        if not isinstance(payload, dict):
            raise RuntimeError(f"飞书接口响应格式异常: HTTP {resp.status_code}")
        code = payload.get("code")
        if code != 0:
            raise RuntimeError(
                f"飞书接口失败: code={code} msg={payload.get('msg')} http={resp.status_code}"
            )
        return payload

    # ── 文档内容拉取 ──────────────────────────────────

    async def fetch_doc(self, doc_token: str) -> FeishuDocContent:
        """拉取飞书文档完整内容（Markdown 格式）。"""
        logger.info("【飞书】文档拉取开始")
        async with self._new_client() as client:
            # 获取文档基本信息
            meta = await self._api_get(client, f"/docx/v1/documents/{doc_token}")
            title = (
                ((meta.get("data") or {}).get("document") or {}).get("title")
                or doc_token
            )

            # 获取文档 block 列表
            all_blocks: list[dict] = []
            page_token: str | None = None
            for _ in range(_MAX_PAGES):
                params: dict[str, Any] = {"page_size": 500}
                if page_token:
                    params["page_token"] = page_token
                data = await self._api_get(
                    client, f"/docx/v1/documents/{doc_token}/blocks", params
                )
                block_data = data.get("data") or {}
                all_blocks.extend(block_data.get("items") or [])
                if not block_data.get("has_more"):
                    break
                page_token = block_data.get("page_token")

        # 提取纯文本
        body = self._blocks_to_text(all_blocks)

        logger.info(
            "【飞书】文档拉取完成 | blocks=%d | body_len=%d",
            len(all_blocks), len(body),
        )
        return FeishuDocContent(title=title, body=body, blocks=all_blocks)

    def _blocks_to_text(self, blocks: list[dict]) -> str:
        """递归提取 block 树中的文本内容。"""
        parts: list[str] = []

        for block in blocks:
            block_type = block.get("block_type", 0)
            text_elements = block.get("text", {}).get("elements", [])

            # 提取文本
            line_parts: list[str] = []
            for el in text_elements:
                if el.get("text_run"):
                    line_parts.append(el["text_run"].get("content", ""))

            line = "".join(line_parts)

            # 标题加前缀
            if block_type == 2:  # 一级标题
                parts.append(f"# {line}")
            elif block_type == 3:  # 二级标题
                parts.append(f"## {line}")
            elif block_type == 4:
                parts.append(f"### {line}")
            elif line.strip():
                parts.append(line)

            # 递归子 block
            children = block.get("children", [])
            if children:
                parts.append(self._blocks_to_text(children))

        return "\n\n".join(parts)

    # ── 文档权限拉取（ACL） ───────────────────────────

    async def fetch_permission_members(
        self,
        doc_token: str,
        doc_type: str = "docx",
    ) -> list[dict[str, Any]]:
        """获取云文档协作者列表。

        官方接口：GET /open-apis/drive/v1/permissions/:token/members
        - type 必填，需与 token 对应的资源类型一致（docx/doc/sheet/file/wiki/bitable）
        - fields 指定才返回 name/type 等附加字段（需通讯录字段权限）
        """
        items: list[dict[str, Any]] = []
        page_token: str | None = None
        async with self._new_client() as client:
            for _ in range(_MAX_PAGES):
                params: dict[str, Any] = {
                    "type": doc_type,
                    "fields": "name,type",
                }
                if page_token:
                    params["page_token"] = page_token
                payload = await self._api_get(
                    client, f"/drive/v1/permissions/{doc_token}/members", params
                )
                data = payload.get("data") or {}
                batch = data.get("items") or []
                if isinstance(batch, list):
                    items.extend(item for item in batch if isinstance(item, dict))
                if not data.get("has_more") or not data.get("page_token"):
                    break
                page_token = str(data.get("page_token"))
        return items

    async def fetch_permission_public(
        self,
        doc_token: str,
        doc_type: str = "docx",
    ) -> dict[str, Any]:
        """获取云文档权限设置（链接分享/外部访问等）。

        官方接口：GET /open-apis/drive/v1/permissions/:token/public
        """
        async with self._new_client() as client:
            payload = await self._api_get(
                client,
                f"/drive/v1/permissions/{doc_token}/public",
                {"type": doc_type},
            )
        permission_public = (payload.get("data") or {}).get("permission_public")
        if not isinstance(permission_public, dict):
            raise RuntimeError("响应缺少 permission_public")
        return permission_public

    async def fetch_acl(self, doc_token: str, doc_type: str = "docx") -> Acl:
        """拉取文档 ACL；任何失败都抛 ConnectorAclError（不静默降级为 inherit）。"""
        try:
            members = await self.fetch_permission_members(doc_token, doc_type)
            public = await self.fetch_permission_public(doc_token, doc_type)
        except ConnectorAclError:
            raise
        except Exception as exc:  # noqa: BLE001 - 统一升级为带上下文的 ACL 错误
            raise ConnectorAclError("feishu", doc_token, str(exc)) from exc
        return self.build_acl(members, public)

    async def fetch_acl_and_identities(
        self,
        doc_token: str,
        doc_type: str = "docx",
    ) -> tuple[Acl, list[SourceIdentity]]:
        """一次拉取同时得到 ACL 与协作者身份（避免重复请求权限接口）。"""
        try:
            members = await self.fetch_permission_members(doc_token, doc_type)
            public = await self.fetch_permission_public(doc_token, doc_type)
        except ConnectorAclError:
            raise
        except Exception as exc:  # noqa: BLE001
            raise ConnectorAclError("feishu", doc_token, str(exc)) from exc
        return self.build_acl(members, public), self.build_identities(members)

    @staticmethod
    def _member_kind(member: dict[str, Any]) -> str:
        """判定协作者是 user 还是 group（chat/department/group/wiki_space_member）。"""
        mid = str(member.get("member_id") or "").strip()
        kind = str(member.get("type") or "").strip().lower()
        if kind == IDENTITY_USER:
            return IDENTITY_USER
        if kind in _GROUP_MEMBER_TYPES:
            return IDENTITY_GROUP
        if kind:
            return "unknown"
        # 兼容未开通字段权限导致 type 缺失的场景：按 member_type / ID 前缀推断。
        member_type = str(member.get("member_type") or "").strip().lower()
        if member_type in {"email", "openid", "unionid", "userid"}:
            return IDENTITY_USER
        if member_type == "openchat":
            return IDENTITY_GROUP
        if member_type == "opendepartmentid":
            return IDENTITY_GROUP
        if mid.startswith("oc_"):
            return IDENTITY_GROUP
        if mid.startswith(("ou_", "on_")):
            return IDENTITY_USER
        if mid.startswith("od_"):
            return IDENTITY_GROUP
        return "unknown"

    @classmethod
    def build_acl(
        cls,
        members: list[dict[str, Any]] | None,
        public: dict[str, Any] | None,
    ) -> Acl:
        """协作者 + 链接分享设置 → Acl。

        - anyone_* 链接分享：public（互联网可读）→ 平台 public
        - tenant_*/partner_tenant_*：组织内获得链接可读 → inherit（叠加知识库可见范围，更保守）
        - closed 或未知/缺失：restricted + 协作者白名单（名单为空也保持 restricted，fail-closed）
        """
        allow_users: list[str] = []
        allow_groups: list[str] = []
        for member in members or []:
            if not isinstance(member, dict):
                continue
            member_id = str(member.get("member_id") or "").strip()
            if not member_id:
                continue
            kind = cls._member_kind(member)
            if kind == IDENTITY_USER:
                if member_id not in allow_users:
                    allow_users.append(member_id)
            elif kind == IDENTITY_GROUP:
                if member_id not in allow_groups:
                    allow_groups.append(member_id)
            else:
                logger.warning(
                    "【飞书】协作者类型未知，未纳入 ACL 白名单 | type=%s member_type=%s member_id=%s",
                    member.get("type"), member.get("member_type"), member_id,
                )

        entity = str((public or {}).get("link_share_entity") or "").strip().lower()
        if entity in _PUBLIC_LINK_SHARE:
            return Acl(mode="public")
        if entity in _INHERIT_LINK_SHARE:
            return Acl(mode="inherit")
        if entity != "closed":
            logger.warning(
                "【飞书】链接分享设置缺失或未知，按受限处理 | link_share_entity=%r",
                entity,
            )
        return Acl(
            mode="restricted",
            allow_users=allow_users,
            allow_groups=allow_groups,
        )

    @classmethod
    def build_identities(
        cls,
        members: list[dict[str, Any]] | None,
    ) -> list[SourceIdentity]:
        """协作者列表 → 源端身份（供 external_identity_map 核对/自动匹配）。"""
        identities: list[SourceIdentity] = []
        seen: set[tuple[str, str]] = set()
        for member in members or []:
            if not isinstance(member, dict):
                continue
            member_id = str(member.get("member_id") or "").strip()
            if not member_id:
                continue
            kind = cls._member_kind(member)
            if kind not in {IDENTITY_USER, IDENTITY_GROUP}:
                continue
            key = (kind, member_id)
            if key in seen:
                continue
            seen.add(key)
            display_name = str(member.get("name") or "").strip()
            email = ""
            if kind == IDENTITY_USER:
                if str(member.get("member_type") or "").strip().lower() == "email":
                    email = member_id
            identities.append(
                SourceIdentity(
                    source_type="feishu",
                    identity_type=kind,
                    external_id=member_id,
                    display_name=display_name,
                    email=email,
                )
            )
        return identities

    # ── 转换为 SyncItem ───────────────────────────────

    def to_sync_items(
        self,
        doc: FeishuDocContent,
        kb_id: int,
        source_ref: str,
        source_url: str = "",
    ) -> list[SyncItem]:
        """将飞书文档转换为统一的 SyncItem 格式。"""
        item = SyncItem(
            kb_id=kb_id,
            source_type="feishu",
            source_ref=source_ref,
            source_url=source_url or f"https://{os.getenv('FEISHU_DOMAIN','feishu.cn')}/docx/{source_ref}",
            item_title=doc.title,
            content_text=doc.body,
            knowledge_type="document",
            parse_mode="text",
            ext_attrs={"source": "feishu", "doc_token": source_ref},
        )
        return [item]
