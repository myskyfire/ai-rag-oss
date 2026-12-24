"""数据源连接器统一契约（P0 抽象层）。

所有外部源连接器实现 BaseConnector，产出统一的 SyncItem；SyncOrchestrator
只依赖本契约，不再用 if source_type == ... 硬编码调度。

字段命名沿用现有入库流水线的驼峰键（kbId/sourceType/sourceRef/...），
SyncItem.to_payload() 产出与旧 connector 完全一致的 dict，保证既有行为不变。
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


INCREMENTAL = "incremental"
ACL = "acl"
DELETE_RECONCILE = "delete_reconcile"
WEBHOOK = "webhook"
SYNCABLE = "syncable"

# 源端身份类别（与 external_identity_map.identity_type 取值对齐）
IDENTITY_USER = "user"
IDENTITY_GROUP = "group"


class ConnectorAclError(RuntimeError):
    """源端 ACL 拉取失败。

    为什么单独定义异常而不是返回默认 Acl：受限文档一旦被当成 inherit 入库，
    就会对知识库范围内的所有用户可见（越权）。因此拉取失败必须让本次同步明确失败，
    由调用方决定重试或通过配置（aclPullEnabled=false）显式回退到继承知识库范围——
    不允许静默降级。
    """

    def __init__(self, source_type: str, source_ref: str, reason: str) -> None:
        self.source_type = source_type
        self.source_ref = source_ref
        self.reason = reason
        super().__init__(f"[{source_type}] ACL 拉取失败 | source_ref={source_ref} | {reason}")


@dataclass
class SourceIdentity:
    """源端身份（用户/组）上报契约。

    连接器在拉取文档 ACL 时顺带产出协作者/授权成员身份，由编排器统一写入
    external_identity_map，供平台管理员核对或按 email/mobile 自动匹配平台用户。
    外部 ID 未映射时检索侧 fail-closed（不匹配），所以上报缺失只会导致"看不到"，
    不会导致越权。

    - identity_type: user | group
    - external_id:   源端稳定标识（飞书 openid/chat_id/department_id，Confluence accountId/组名）
    - display_name:  展示名，便于管理员在映射页面核对
    - email/mobile:  仅 user 有值，供自动匹配平台 sys_user（可选）
    """

    source_type: str = ""
    identity_type: str = IDENTITY_USER
    external_id: str = ""
    display_name: str = ""
    email: str = ""
    mobile: str = ""

    def __post_init__(self) -> None:
        self.source_type = (self.source_type or "").strip().lower()
        self.identity_type = (self.identity_type or IDENTITY_USER).strip().lower()
        self.external_id = (self.external_id or "").strip()
        self.display_name = (self.display_name or "").strip()
        self.email = (self.email or "").strip().lower()
        self.mobile = (self.mobile or "").strip()

    @property
    def valid(self) -> bool:
        return bool(self.external_id) and self.identity_type in {IDENTITY_USER, IDENTITY_GROUP}

    def to_record(self) -> dict[str, Any]:
        """产出写库记录（键名对齐 external_identity_map 列与 MySQLClient 入参）。"""
        return {
            "source_type": self.source_type,
            "identity_type": self.identity_type,
            "external_id": self.external_id,
            "display_name": self.display_name,
            "email": self.email if self.identity_type == IDENTITY_USER else "",
            "mobile": self.mobile if self.identity_type == IDENTITY_USER else "",
        }


@dataclass
class Acl:
    """文档级 ACL。mode=inherit 继承知识库可见范围；restricted 走白名单。

    个人级精确映射为主链路（allow_users/deny_users），组级映射为补充。
    外部 ID 经 external_identity_map 映射为平台 ID；未映射一律不匹配（fail-closed）。
    """

    mode: str = "inherit"  # inherit | public | restricted
    allow_users: list[str] = field(default_factory=list)
    deny_users: list[str] = field(default_factory=list)
    allow_groups: list[str] = field(default_factory=list)
    deny_groups: list[str] = field(default_factory=list)

    def to_payload(self) -> dict[str, Any]:
        return {
            "mode": self.mode,
            "allowUsers": list(self.allow_users),
            "denyUsers": list(self.deny_users),
            "allowGroups": list(self.allow_groups),
            "denyGroups": list(self.deny_groups),
        }

    @classmethod
    def from_payload(cls, value: dict[str, Any] | None) -> "Acl":
        if not value:
            return cls()
        return cls(
            mode=value.get("mode", "inherit"),
            allow_users=list(value.get("allowUsers") or []),
            deny_users=list(value.get("denyUsers") or []),
            allow_groups=list(value.get("allowGroups") or []),
            deny_groups=list(value.get("denyGroups") or []),
        )


@dataclass
class SyncItem:
    """统一同步数据格式。

    P0 字段沿用旧入库流水线的驼峰键，保证既有行为不变；
    P2+ 参照 WeKnora ``types.FetchedItem`` 补齐外部源通用字段
    （external_id/updated_at/is_deleted/content_type/metadata 等），
    让新连接器有与业界一致的表达能力。新字段均有默认值，旧调用方零改动。
    """

    kb_id: int
    source_type: str = "manual"
    source_ref: str = ""
    source_url: str = ""
    item_title: str = ""
    content_text: str = ""
    knowledge_type: str = "document"
    parse_mode: str = "text"
    ext_attrs: dict[str, Any] = field(default_factory=dict)
    acl: Acl = field(default_factory=Acl)
    external_version: str | None = None
    followup_task_types: list[str] = field(
        default_factory=lambda: ["parse", "chunk", "embed", "index"]
    )
    # ── 对齐 WeKnora FetchedItem（P2+ 新增，全部可选、向后兼容）──
    external_id: str = ""            # 源系统唯一 ID（对应 FetchedItem.ExternalID）
    updated_at: str | None = None    # 源端最后修改时间 ISO8601（增量指纹依据）
    created_at: str | None = None    # 源端创建时间
    is_deleted: bool = False         # 源端已删除（删除对账信号）
    content_type: str = ""           # MIME：text/markdown、text/html、application/pdf...
    file_name: str = ""              # 建议文件名
    metadata: dict[str, Any] = field(default_factory=dict)  # 额外元数据
    source_resource_id: str = ""     # 所属资源（文件夹/空间）ID
    retry_on_failure: bool = False   # 单条 ingest 失败是否要求重试

    def to_payload(self) -> dict[str, Any]:
        """产出与旧 connector 一致的入库 dict，并附带 acl 与源端通用字段。"""
        payload: dict[str, Any] = {
            "kbId": self.kb_id,
            "sourceType": self.source_type,
            "sourceRef": self.source_ref,
            "sourceUrl": self.source_url,
            "itemTitle": self.item_title,
            "contentText": self.content_text,
            "knowledgeType": self.knowledge_type,
            "parseMode": self.parse_mode,
            "extAttrs": self.ext_attrs,
            "acl": self.acl.to_payload(),
            "followupTaskTypes": list(self.followup_task_types),
        }
        if self.external_version is not None:
            payload["externalVersion"] = self.external_version
        # 新字段仅在有值时输出，避免改变既有入库 dict 的形状（测试与下游零影响）。
        if self.external_id:
            payload["externalId"] = self.external_id
        if self.updated_at:
            payload["updatedAt"] = self.updated_at
        if self.created_at:
            payload["createdAt"] = self.created_at
        if self.is_deleted:
            payload["isDeleted"] = True
        if self.content_type:
            payload["contentType"] = self.content_type
        if self.file_name:
            payload["fileName"] = self.file_name
        if self.metadata:
            payload["metadata"] = self.metadata
        if self.source_resource_id:
            payload["sourceResourceId"] = self.source_resource_id
        if self.retry_on_failure:
            payload["retryOnFailure"] = True
        return payload


@dataclass
class SyncCursor:
    """结构化增量游标，对齐 WeKnora ``types.SyncCursor``。

    - last_sync_time: 上次同步水位（ISO8601）
    - connector_cursor: 连接器自定义状态（分页 token、offset、每节点指纹 map 等）
    - last_schema_hash: 上次全量同步的结构哈希，用于检测范围/schema 变化

    同步失败时也应尽量持久化 cursor（WeKnora datasource_service.go:802 的做法），
    让恢复后从水位续传而非全量重灌。
    """

    last_sync_time: str | None = None
    connector_cursor: dict[str, Any] = field(default_factory=dict)
    last_schema_hash: str = ""

    def to_payload(self) -> dict[str, Any]:
        return {
            "lastSyncTime": self.last_sync_time,
            "connectorCursor": dict(self.connector_cursor),
            "lastSchemaHash": self.last_schema_hash,
        }

    @classmethod
    def from_payload(cls, value: dict[str, Any] | None) -> "SyncCursor | None":
        if not value:
            return None
        return cls(
            last_sync_time=value.get("lastSyncTime") or value.get("last_sync_time"),
            connector_cursor=dict(value.get("connectorCursor") or value.get("connector_cursor") or {}),
            last_schema_hash=value.get("lastSchemaHash") or value.get("last_schema_hash") or "",
        )


@dataclass
class Discovery:
    """discover 结果：本次需要处理的文档引用 + 全量引用（用于删除对账）+ 增量游标。

    next_cursor 既接受旧的裸 dict，也接受结构化 SyncCursor；
    orchestrator 统一用 SyncCursor.from_payload 归一化。
    """

    refs: list[str] = field(default_factory=list)
    current_refs: list[str] = field(default_factory=list)
    next_cursor: dict[str, Any] | SyncCursor | None = None

    @classmethod
    def from_refs(cls, refs: list[str]) -> "Discovery":
        """一次性/无法枚举全量的源：current_refs 留空表示跳过删除对账。"""
        return cls(refs=list(refs), current_refs=[])


class BaseConnector:
    """连接器契约。子类至少实现 SOURCE_TYPE 与 fetch_sync_items。

    默认 CAPABILITIES 仅 SYNCABLE；支持增量/ACL/删除对账的源显式声明，
    执行面据此决定是否传 cursor、是否写 ACL、是否做对账。
    """

    SOURCE_TYPE: str = ""
    CAPABILITIES: frozenset[str] = frozenset({SYNCABLE})

    def __init__(self, config: dict[str, Any] | None = None) -> None:
        self.config: dict[str, Any] = config or {}

    @property
    def source_type(self) -> str:
        return self.SOURCE_TYPE

    @property
    def enabled(self) -> bool:
        """凭据/配置齐全可用。默认 True，子类按需要覆盖。"""
        return True

    def has(self, capability: str) -> bool:
        return capability in self.CAPABILITIES

    async def authenticate(self) -> None:
        """建立认证态（如换取 token）。无认证的源默认无操作。"""
        return None

    async def discover(self, cursor: dict[str, Any] | None = None) -> Discovery:
        """列出本次变更的 source_ref。默认实现返回空，由 fetch_sync_items 自带 refs 的源覆盖。"""
        return Discovery()

    async def fetch(self, source_ref: str) -> SyncItem:
        """拉取单个文档并归一化为 SyncItem。子类必须实现。"""
        raise NotImplementedError

    async def fetch_sync_items(self, cursor: dict[str, Any] | None = None) -> list[SyncItem]:
        """批量拉取。默认按 discover 的 refs 逐个 fetch；一次性源可直接覆盖。"""
        discovery = await self.discover(cursor)
        items: list[SyncItem] = []
        for ref in discovery.refs:
            items.append(await self.fetch(ref))
        return items

    async def fetch_acl(self, source_ref: str) -> Acl:
        """拉取文档 ACL。声明 ACL 能力的源应覆盖；默认继承知识库可见范围。"""
        return Acl()

    async def fetch_acl_or_config(self, source_ref: str) -> Acl:
        """带开关的 ACL 拉取入口：aclPullEnabled=false 时显式回退为继承知识库范围。

        默认开启：连接器声明了 ACL 能力，就应默认按源端真实权限入库，
        而不是让管理员以为"配了权限"实际却是公开。真实源端缺少权限时，
        fetch_acl 抛 ConnectorAclError 让本次同步失败并把原因写进日志，
        由管理员决定补权限或显式关闭开关。
        """
        if not self.acl_pull_enabled:
            return Acl(mode="inherit")
        return await self.fetch_acl(source_ref)

    @property
    def acl_pull_enabled(self) -> bool:
        value = self.config.get("aclPullEnabled", True)
        if isinstance(value, bool):
            return value
        if isinstance(value, str):
            return value.strip().lower() not in {"false", "0", "no", "off", ""}
        return bool(value)

    async def collect_identities(self, source_refs: list[str] | None = None) -> list[SourceIdentity]:
        """上报源端身份（用户/组）供 external_identity_map 核对与自动匹配。

        可选扩展点：支持 ACL 的源在拉取权限名单时顺带产出 SourceIdentity，
        编排器统一调本方法并写入映射表，接入新源无需改编排器。
        默认无身份上报；编排器已捕获异常，失败只降级为无新身份。
        """
        return []
