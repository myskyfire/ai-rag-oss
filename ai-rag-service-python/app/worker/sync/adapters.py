"""内置连接器适配器：把既有 Feishu/Confluence/WebUrl 连接器接到 BaseConnector 契约。

适配器复用原连接器的 fetch + to_sync_items 逻辑，行为与迁移前一致；
差异仅在：凭据解密、kbId/sourceRef 等运行参数通过 config 注入，
产出统一 SyncItem（含 acl 字段，默认 inherit）。

新增内置源：写一个 Adapter 并在 connector_registry.default_registry() 注册即可。
外部源无需改这里——放 extensions/connectors/ 目录即可被发现。
"""

from __future__ import annotations

from typing import Any

from app.worker.sync.base_connector import (
    ACL,
    DELETE_RECONCILE,
    SYNCABLE,
    Acl,
    BaseConnector,
    Discovery,
    SyncItem,
)
from app.worker.sync.datasource_crypto import decrypt_credential_cipher


def _kb_id(config: dict[str, Any]) -> int:
    return int(config.get("kbId", 1))


class FeishuConnectorAdapter(BaseConnector):
    SOURCE_TYPE = "feishu"
    CAPABILITIES = frozenset({SYNCABLE, ACL, DELETE_RECONCILE})

    @property
    def enabled(self) -> bool:
        return bool(self.config.get("credentialCipher"))

    async def authenticate(self) -> None:
        # 凭据在 fetch 内按需解密（tenant_access_token 由原连接器缓存），此处无需预热。
        return None

    async def discover(self, cursor: dict[str, Any] | None = None) -> Discovery:
        ref = str(
            self.config.get("docId")
            or self.config.get("sourceRef")
            or ""
        ).strip()
        if not ref:
            raise ValueError("Feishu docId is required")
        # 单文档源：当前引用集合就是该 ref，供删除对账使用。
        return Discovery(refs=[ref], current_refs=[ref])

    async def fetch(self, source_ref: str) -> SyncItem:
        from app.worker.sync.feishu_connector import FeishuConnector

        credentials = decrypt_credential_cipher(self.config.get("credentialCipher", ""))
        connector = FeishuConnector(
            app_id=credentials["appId"], app_secret=credentials["appSecret"]
        )
        if not connector.enabled:
            raise ValueError("Feishu credentials are required")
        doc = await connector.fetch_doc(source_ref)
        items = connector.to_sync_items(
            doc,
            kb_id=_kb_id(self.config),
            source_ref=source_ref,
            source_url=self.config.get("docUrl", ""),
        )
        if not items:
            raise ValueError("Feishu document produced no synchronizable content")
        item = items[0]
        item.acl = await self.fetch_acl(source_ref)
        return item

    async def fetch_acl(self, source_ref: str) -> Acl:
        # 飞书文档 ACL 需后续接权限 API；当前无源端 ACL 时继承知识库可见范围（fail-closed 由检索侧保证）。
        return Acl(mode="inherit")


class ConfluenceConnectorAdapter(BaseConnector):
    SOURCE_TYPE = "confluence"
    CAPABILITIES = frozenset({SYNCABLE, ACL, DELETE_RECONCILE})

    @property
    def enabled(self) -> bool:
        return bool(self.config.get("credentialCipher") and self.config.get("baseUrl"))

    async def discover(self, cursor: dict[str, Any] | None = None) -> Discovery:
        page_id = str(self.config.get("pageId") or self.config.get("sourceRef") or "").strip()
        if not page_id:
            return Discovery()
        from app.worker.sync.confluence_connector import ConfluenceConnector

        key = ConfluenceConnector.document_key(page_id)
        return Discovery(refs=[key], current_refs=[key])

    async def fetch(self, source_ref: str) -> SyncItem:
        from app.worker.sync.confluence_connector import ConfluenceConnector

        credentials = decrypt_credential_cipher(
            self.config.get("credentialCipher", ""),
            required_fields=("token",),
            label="Confluence",
        )
        connector = ConfluenceConnector(
            base_url=self.config.get("baseUrl", ""), token=credentials["token"]
        )
        if not connector.enabled:
            raise ValueError("Confluence baseUrl and token are required")
        # source_ref 形如 cf_<pageId>，还原 pageId 供原连接器 fetch_page。
        page_id = source_ref[3:] if source_ref.startswith("cf_") else source_ref
        page = await connector.fetch_page(page_id)
        items = connector.to_sync_items(
            page,
            kb_id=_kb_id(self.config),
            source_ref=source_ref,
            source_url=self.config.get("pageUrl", ""),
        )
        if not items:
            raise ValueError("Confluence page produced no synchronizable content")
        item = items[0]
        item.acl = await self.fetch_acl(source_ref)
        return item

    async def fetch_acl(self, source_ref: str) -> Acl:
        return Acl(mode="inherit")


class WebUrlConnectorAdapter(BaseConnector):
    SOURCE_TYPE = "url_import"
    CAPABILITIES = frozenset({SYNCABLE})

    @property
    def enabled(self) -> bool:
        return bool(self.config.get("url"))

    async def discover(self, cursor: dict[str, Any] | None = None) -> Discovery:
        url = str(self.config.get("url") or self.config.get("sourceRef") or "").strip()
        if not url:
            return Discovery()
        return Discovery(refs=[url], current_refs=[])

    async def fetch(self, source_ref: str) -> SyncItem:
        from app.worker.sync.web_url_connector import LinkPolicy, WebUrlConnector

        connector = WebUrlConnector(
            allow_private_hosts=bool(self.config.get("allowPrivateHosts", False)),
            link_policy=LinkPolicy.from_config(self.config),
        )
        try:
            page = await connector.fetch(source_ref)
        except ValueError:
            raise
        except Exception as exc:
            raise RuntimeError("Failed to fetch URL content") from exc
        items = connector.to_sync_items(
            page,
            kb_id=_kb_id(self.config),
            source_ref=WebUrlConnector.document_key(page.canonical_url),
        )
        if not items:
            raise ValueError("URL produced no synchronizable content")
        return items[0]
