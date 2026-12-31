# Connector 抽象层设计方案（多源接入底座）

> 状态：P0/P1/P2/P3 已实施；P3 权限继承为本项目自研（WeKnora 无对应能力）。
> 2026-12-23 增量：源端 ACL 真实拉取（飞书/Confluence 官方 API）+ 身份上报自动匹配 + SourceType 全链路开放化已落地。
> 目标：把当前"每接一个源就改三处硬编码"的接入方式，改造成"实现接口 + 注册即可"的插件化接入，并守住权限继承底线。
> 原则：复用项目已有的扩展体系（`docs/extension-guide.md` 的 L2 扩展点），不另起炉灶。
> 本文所有"现状"结论均以源码为准，标注了文件路径。
>
> **已定决策（2026-12-18）**：
> 1. ACL 身份映射采用**个人级精确映射一步到位**，组映射作为补充，不做"先组级再个人级"的分期。
> 2. 扩展分工采用 **Python 目录扩展优先**：新增数据源默认放 `extensions/connectors/`，无需编译；Java descriptor 仅在需要配置 Schema/凭据加密时才必需。

---

## 1. 为什么需要这一层

上一轮讨论确认：作为开源企业级知识库底座，多源接入是必答题。但正确答案不是"接很多源"，而是"让任何源都能低成本接进来，并守住权限继承"。

当前代码距离这个目标差在三处**硬编码分支**——每加一个源都要改：

| # | 硬编码点 | 文件 | 后果 |
|---|---|---|---|
| 1 | `SourceType` 封闭枚举 | `ai-rag-common/.../domain/enums/SourceType.java` | 加源必须改公共枚举并重新发版 |
| 2 | `DataSourceConfigCodec` 的 `if (FEISHU) / else if (CONFLUENCE) / else if (URL_IMPORT)` | `ai-rag-service/.../application/datasource/DataSourceConfigCodec.java` | 配置校验、凭据加密、脱敏、执行配置四件事每个源重写一遍 |
| 3 | `SyncOrchestrator.run_sync()` 的 `if source_type == "feishu"/"confluence"/"url_import"` | `ai-rag-service-python/app/worker/sync/sync_orchestrator.py` | 执行面加源必须改 Python 主线 |

抽象层要做的，就是把这三处收敛成**两个注册表 + 一个统一契约**。

---

## 2. 现状盘点（可复用的骨架）

好消息是，底座骨架已经存在，本方案是"补齐抽象"而非"推倒重来"：

### 2.1 Java 控制面（已具备）

- **`ExtensionRegistry<T extends ExtensionPoint>`**（`com/airag/extension/`）：通用注册表，Spring Bean + SPI 双发现，同名冲突先注册者胜出，`describe()` 可诊断。已被 `WebSearchProvider` 使用。
- **`DataSourceUseCase`**（`application/datasource/`）：数据源 CRUD、`triggerSync()`（建 `source_sync_run` + 派发 sync task）、`retrySyncRun()`（仅失败批次）、`listSyncRuns()`、`reconcileAfterSync()`（源删对账）。
- **`kb_data_source` 表**：`source_name / source_type / kb_id / config_json / sync_mode / last_sync_at / status`。凭据以 AES-GCM 密文落 `config_json.credentialCipher`。
- **`source_sync_run` 表**：完整进度与计数（total/synced/created/updated/unchanged/deleted/failed/traceId/taskCode）。
- **`SearchPermissionFilterService`**：KB 级权限白名单（public / kb_member / owned），有"无权限哨兵 `-1`"防全库越权——但**只有 KB 级，没有文档级 ACL**。

### 2.2 Python 执行面（已具备）

- **`SyncItem` 统一格式**（现定义在 `base_connector.py`，2026-12-29 代码校准；早期曾寄生在 `feishu_connector.py`）：`kb_id / source_type / source_ref / source_url / item_title / content_text / knowledge_type / parse_mode / ext_attrs`。
- **`upsert_sync_item()`**（`app/infra/mysql_client.py`）：幂等键 `source_type::source_ref`，`content_hash` 只判内容变化不决定文档身份，产出 `sync_disposition`（created/updated/unchanged）——**身份与版本解耦的设计已经正确，保留**。
- **`ParserRegistry`**（`app/worker/ingest/parser_registry.py`）：`BaseParser` + `extensions/parsers/` 目录自动发现 + 环境变量覆盖目录 + 单文件异常隔离。这是执行面注册表的现成范本。
- **三个连接器**：`FeishuConnector` / `ConfluenceConnector` / `WebUrlConnector`，各自实现认证与拉取，但**没有共同接口**，靠 orchestrator 的 if/else 调度。

### 2.3 缺口总结

1. 类型封闭 → 需要开放注册表；
2. 配置逻辑分散 → 需要 Schema 驱动，把 per-source 逻辑下沉到连接器自身；
3. 连接器无共同契约 → 需要 `BaseConnector`；
4. ACL 只到 KB 级 → 需要文档级 ACL 字段 + 检索过滤钩子（**最高优先级，安全底线**）。

---

## 2.5 参照 WeKnora 真实源码的校准（2026-12-18）

设计落地前对照了本地 WeKnora 源码（`E:/work/gitee workspace/WeKnora`），
核心接口见 `internal/datasource/connector.go`，数据模型见 `internal/types/datasource.go`。
结论：**连接器骨架可以抄作业，权限继承必须自研**。

| 维度 | WeKnora 真实实现 | 本项目方案 | 处置 |
|---|---|---|---|
| 核心接口 | `Type/Validate/ListResources(parentID)/FetchAll/FetchIncremental` | `BaseConnector: authenticate/discover/fetch/fetch_acl` | 保留本项目接口（已落地、行为不变），但补齐数据模型 |
| 数据模型 | `FetchedItem{ExternalID, Content, ContentType, UpdatedAt, IsDeleted, Metadata, URL}` | 原 `SyncItem` 无这些字段 | **已对齐**：SyncItem 补 external_id/updated_at/is_deleted/content_type/metadata 等（P2+） |
| 增量游标 | `SyncCursor{LastSyncTime, ConnectorCursor map, LastSchemaHash}`，失败也持久化 | 原 `Discovery.next_cursor` 裸 dict | **已对齐**：新增 `SyncCursor` 结构化定义（P2+） |
| 资源目录 | `ListResources(parentID)` 懒加载层级树 | 原 discover 仅返回 refs | 记录为 P4 增强项（当前三个源均单文档/单页，不需要层级选择） |
| 流式同步 | `StreamingConnector.FetchStream` + `Checkpoint` 逐条入库、断点续传 | 一次性返回 items 列表 | 记录为 P4 增强项（大站点源接入时必需，当前源数据量小） |
| 部分失败 | `PartialFetchError` / `IsolatesItemIngestFailures` | 单条失败记 failedCount | 基本够用，记录为后续优化 |
| **源端 ACL 继承** | **完全没有**（FetchedItem/DataSourceConfig 无权限字段；源码里 permission 全指 API token scope） | 本项目 P3 文档级 ACL + 身份映射 + fail-closed | **本项目自研差异化能力**，无现成实现可抄 |

> 校准结论：WeKnora 解决了"如何把各种源接进来"（接口/游标/流式/资源树），
> 但没有解决"接进来后如何继承源端权限"。后者正是企业级底座相对开源工具的关键增量，
> 由本项目 P3 独立实现，测试以 `SourceAclFilterTest`（安全回归标签）锁定。

---

## 3. 总体架构：双层注册表

```
┌────────────────────── Java 控制面 ──────────────────────┐
│  ConnectorRegistry (基于 ExtensionRegistry<Descriptor>)  │
│   · type / label / configSchema / capabilities           │
│   · validateConfig / sealCredentials / publicConfig      │
│   · 发现：通用 schema 零 descriptor；特殊源才 Spring/SPI   │
└──────────────────────────┬───────────────────────────────┘
                           │ 相同的 type 字符串（唯一契约键）
┌──────────────────────────▼───────────────────────────────┐
│  Python 执行面 ConnectorRegistry (仿 ParserRegistry)     │
│   · BaseConnector: discover/fetch/normalize/acl          │
│   · 发现：内置实例 + extensions/connectors/ 目录          │
└──────────────────────────┬───────────────────────────────┘
                           │
                   SyncItem（含 ACL）→ 既有入库流水线
```

**关键决策**：控制面与执行面用**同一个 `type` 字符串**对齐，而不是共享 Java 枚举。这样加源只需两处注册，不需要改公共枚举。

---

## 4. 核心契约

### 4.1 Java：`ConnectorDescriptor extends ExtensionPoint`

放在 `com.airag.application.datasource.spi`：

```java
public interface ConnectorDescriptor extends ExtensionPoint {
    String type();                       // "feishu" / "dingtalk" / ...
    String label();                      // UI 显示名
    List<ConfigField> configSchema();   // 驱动前端动态表单 + 后端校验
    Set<Capability> capabilities();      // INCREMENTAL / ACL / DELETE_RECONCILE / WEBHOOK ...

    default void normalizeConfig(JSONObject config, JSONObject input); // 输入规范化（URL 提取 docId、布尔归一化等）
    void validateConfig(JSONObject config);              // 替代 if/else 校验
    JSONObject sealCredentials(JSONObject config, JSONObject input); // AES-GCM，可返回原样
    JSONObject toPublicConfig(JSONObject config);        // 脱敏，去 credentialCipher
    JSONObject toExecutionConfig(JSONObject config);     // 最小执行配置，去无关字段
}
```

- `ConfigField` 声明 `key/type(secret|text|url|select)/required/options/help`，**一份 schema 同时驱动前端表单和后端校验**，消除"前端能填、后端不认"的偏差。
- `ExtensionRegistry<ConnectorDescriptor>` 复用现成框架，SPI 方式支持外部 jar 零改主线接入（这是开源众包的关键）。

### 4.2 Python：`BaseConnector`

放在 `app/worker/sync/base_connector.py`，仿 `BaseParser` 风格：

```python
class BaseConnector:
    SOURCE_TYPE = ""                 # 与 Java type() 一致
    CAPABILITIES: frozenset[str] = frozenset()

    async def authenticate(self) -> None: ...

    async def discover(self, cursor: dict | None) -> Discovery:
        """返回本次变更清单：docs（新增/更新的 source_ref 列表）+ next_cursor + deleted_refs"""

    async def fetch(self, source_ref: str) -> SyncItem:
        """拉取单个文档，归一化为 SyncItem；ACL 写进 item.acl"""

    async def fetch_acl(self, source_ref: str) -> Acl:
        """capabilities 含 ACL 时实现；失败必须 fail-closed（拒绝访问），不得 fail-open"""

    async def fetch_acl_or_config(self, source_ref: str) -> Acl:
        """带开关的 ACL 拉取入口：aclPullEnabled=false 时显式返回 Acl(mode="inherit")，
        默认走 fetch_acl()。拉取失败抛 ConnectorAclError，不允许静默降级为 inherit"""

    async def collect_identities(self, source_refs: list[str] | None = None) -> list[SourceIdentity]:
        """可选：上报拉取过程中见到的源端用户/组（identity_type + external_id + 可选的
        display_name/email/mobile），编排器统一写入 external_identity_map。默认返回空列表，
        未实现/失败均不影响文档同步（只影响能否自动匹配平台用户，未映射侧 fail-closed）"""
```

`ConnectorAclError` 与 `SourceIdentity` 同定义在 `base_connector.py`（扩展点契约的一部分，新源只依赖这一份文件）。`ConnectorRegistry`（`app/worker/sync/connector_registry.py`）：

- 构造时先注册内置连接器，再扫描 `extensions/connectors/`（可用 `RAG_CONNECTOR_EXTENSIONS_DIR` 覆盖）；
- 单个扩展文件异常隔离（记日志跳过），目录不存在静默跳过；
- `get(source_type)` 找不到时抛明确错误，**不再静默跳过**——杜绝"配了源但没同步、还没人知道"；
- `describe()` 供运维接口展示已安装连接器及来源（builtin/extension）。

### 4.3 统一数据模型：扩展 `SyncItem` 增加 ACL

在 Python 侧新建规范定义（不再寄生在 `feishu_connector.py`）：

```python
@dataclass
class Acl:
    mode: str = "inherit"          # inherit | public | restricted
    allow_users: list[str] = ...   # 源系统用户标识（外部 ID）
    allow_groups: list[str] = ...
    deny_users: list[str] = ...

@dataclass
class SyncItem:
    # ... 既有字段全部保留 ...
    acl: Acl = field(default_factory=Acl)   # 新增
```

`external_identity_map` 表负责把源系统用户/组 ID 映射到本平台用户/组——这是权限继承能落地的前提（否则 ACL 里全是外部 ID，检索时无法判定）。

**决策：个人级精确映射一步到位。** ACL 判定以"外部用户 → 平台用户"的一对一映射为主链路，组映射（`allow_groups/deny_groups`）作为批量授权的补充，两者同时实现、同时上线。理由：企业源（共享盘、飞书文档）的 ACL 绝大多数按个人/部门授权，只做组级会在"某人单独被授权访问某文档"的场景直接越权或漏授；个人级是权限正确性的地基，不能分期。未映射的外部用户一律视为不匹配（fail-closed），不影响其他用户。

---

## 5. 关键机制设计

### 5.1 源类型开放化

`SourceType` 枚举**保留但降级**为"内置类型常量"，不再作为硬边界：

- `DataSourceUseCase.create()` 改为 `String sourceType` 直接落库，通过 `ConnectorRegistry.get(type)` 校验存在性；
- ~~枚举里加一个 `CUSTOM("custom", "外部扩展")` 作为 UI 兜底~~（2026-12-29 代码校准：`SourceType` 未新增 `CUSTOM` 取值；下拉选项由 `GET /rag/data-sources/connectors` 动态返回，类比 `WebSearchProviderRegistry` 的动态下拉）；
- 已有枚举值继续工作，零迁移成本。

**落地状态（2026-12-23）**：枚举仍保留为内置类型常量，但**已不再是落库/查询/任务的硬边界**——
`DataSourceEntity` / `KnowledgeItemEntity` / `TaskEntity` 的 `sourceType` 已改为 `String`，
`KnowledgeItemRepository` / `TaskRepository` 提供字符串主签名并保留 `SourceType` 重载委托（旧调用零改动）；
`DataSourceUseCase.create()` 以 `ConnectorRegistry.contains(type)` 为主校验、仅未注册类型回退枚举校验，
自定义 type（如 `demo_custom`）可直接建数据源并透传执行配置（单测 `CustomConnectorSourceTypeTest` 锁定）。

### 5.2 配置 Schema 驱动

`DataSourceConfigCodec` 从"四类 if/else"变成"薄壳委托"：

```
createConfig()  → registry.get(type).validateConfig() + sealCredentials()
updateConfig()  → 同上，空凭据沿用旧密文
validateSyncable() → descriptor.capabilities().contains(SYNCABLE) + validateConfig()
toPublicConfig() → descriptor.toPublicConfig()
toExecutionConfig() → descriptor.toExecutionConfig()
```

带来的收益：新源的配置逻辑只写在 descriptor 里；前端表单由 `configSchema()` 自动生成；凭据加密规则可因源而异（飞书用 appId/appSecret，Confluence 用 token）。

### 5.3 增量游标

- `kb_data_source` 增 `sync_cursor` JSON 列（存放 `next_cursor`、水位时间等）——V1.68 已建表；
- `syncOrchestrator` 把上次 cursor 传给 `discover(config, cursor)`，把返回的 `next_cursor` 写回；
- `syncScope=full` 时传 `cursor=null` 强制全量，`incremental` 时用上次游标；
- 无增量能力的连接器在 `capabilities` 里不含 `INCREMENTAL`，UI 层禁用增量选项，避免假增量。

**现状校准（2026-12-29）**：`_fetch_via_registry` 已支持从 `payload.syncCursor` 传入游标，但 `run_sync` 尚未把 `next_cursor` 回写 `kb_data_source.sync_cursor`；三个内置连接器（飞书/Confluence/URL）均为单文档源，不产出目录级游标。`Capability.INCREMENTAL` 目前是预留位，内置连接器均未声明。

### 5.4 删除对账（复用既有）

`DataSourceUseCase.reconcileAfterSync(sourceId, currentRefs)` 实现"DB 有、源端无 → 软删"。抽象层约定：

- `discover()` 返回 `currentRefs`（全量模式下为源端当前所有稳定 ID）；
- orchestrator 在成功批次末尾调用一次对账；
- `capabilities` 不含 `DELETE_RECONCILE` 的源跳过对账（如纯 webhook 推送型）。

**现状校准（2026-12-29）**：`sync_orchestrator.run_sync` 不在成功批次末尾直接软删（返回 `deletedCount=0`）；浏览器直调 `/reconcile` 已禁用，删除统一走 `SourceSyncPreviewUseCase` 的「认证 worker inventory → 变更预览 → 管理员审批 → 清理」受控流程。内置飞书/Confluence 适配器 `discover()` 返回单元素 `current_refs`，URL 源返回空列表跳过对账。

### 5.5 权限继承（安全底线）

这是整个方案最重要的一节。**禁止 fail-open**。

1. **入库**：`upsert_sync_item()` 把 `item.acl` 写入 `kb_item.acl_json`；无 ACL 能力的源写 `{mode:"inherit"}`，表示继承知识库的 `visibility_scope`。
2. **身份映射（个人级一步到位）**：连接器 discover/fetch 时若拿到源端用户/组，经 `external_identity_map` 映射为本平台 ID；
   - **用户级**：`allow_users/deny_users` 里的每个外部用户 ID 精确映射到一个平台 `user_id`，判定用户身份以此为准；
   - **组级（补充）**：`allow_groups/deny_groups` 映射为平台组/团队，用于部门批量授权；
   - deny 一律优先于 allow（无论个人还是组）；
   - 映射不到的外部用户**不保留、不猜测**，检索时视为不匹配（fail-closed）。
3. **检索过滤**：`SearchPermissionFilterService` 在现有 KB 白名单之后追加**文档级过滤**：
   - `mode=public` → 继承 KB 规则；
   - `mode=inherit` → 继承 KB 的 `visibility_scope`；
   - `mode=restricted` → 仅 allow_users/allow_groups 命中当前用户可通过，deny 优先；
   - **ACL 字段缺失或解析失败且源声明了 ACL 能力 → 视为 restricted（拒绝），绝不退回 public**。
4. **审计**：权限过滤结果为"拒绝"时记审计日志（沿用现有 `AuditTrailInterceptor` 的 `outcome` 六态）。
5. **管理端可见性**：KB 文档列表对无权限文档只显示"[受源系统权限保护]"，不泄露标题与正文。

> 落地分期：ACL 字段与 fail-closed 过滤必须随第一批连接器一起上线，不能作为"以后再补"的可选项——否则接共享盘第一类源就可能造成越权事故。

---

## 6. 数据流时序

```
用户/定时 → triggerSync()
   → 建 source_sync_run + sync task(payload 含 type/config/cursor)
   → Python task consumer → SyncOrchestrator.run_sync()
       → registry.get(type) → connector.authenticate(config)
       → connector.discover(config, cursor) → {refs, deleted_refs, next_cursor}
       → 逐 ref: connector.fetch() → SyncItem(含 acl)
       → upsert_sync_item() → 写 kb_item(acl_json) + 派生 version
       → 派发 parse/chunk/embed/index 跟进任务（复用现有）
       → reconcileAfterSync() 软删源端已删文档（2026-12-29 校准：`run_sync` 批次末尾不直接软删，`deletedCount=0`；直调 reconcile 已禁用，删除走 §5.4 受控流程）
       → 回写 source_sync_run 进度/计数/cursor（cursor 尚未回写，见 §5.3）
   → 上层检索：KB 白名单 → 文档级 ACL 过滤 → 召回
```

异常语义：单个文档失败不中断批次（记 `failedCount`）；连接器整体不可用（`get` 失败/认证失败）让整批 failed，可 `retrySyncRun()` 重试。

---

## 7. 数据库变更

新增 Flyway 迁移 `V1.68.0__add_connector_acl_and_cursor.sql`（示意）：

```sql
ALTER TABLE kb_data_source ADD COLUMN sync_cursor JSON DEFAULT NULL COMMENT '增量同步游标';

ALTER TABLE kb_item ADD COLUMN acl_json JSON DEFAULT NULL COMMENT '文档级ACL，inherit/public/restricted';

-- 身份映射：用户级（主）与组级（补充）并存，个人级一步到位
-- 注意：id 由应用侧 snowflake 生成（与全库统一），不是 AUTO_INCREMENT
CREATE TABLE IF NOT EXISTS external_identity_map (
  id BIGINT NOT NULL,
  source_type VARCHAR(32) NOT NULL,
  identity_type VARCHAR(16) NOT NULL COMMENT 'user=用户级主映射 / group=组级补充映射',
  external_id VARCHAR(256) NOT NULL COMMENT '源系统用户或组的外部ID',
  platform_id BIGINT DEFAULT NULL COMMENT '映射到的平台 user_id 或 team/group_id，NULL=未映射(fail-closed)',
  display_name VARCHAR(256) DEFAULT NULL COMMENT '源端显示名，便于管理端核对',
  auto_matched TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否由邮箱/手机号自动匹配，需人工复核',
  PRIMARY KEY (id),
  UNIQUE KEY uk_src_identity (source_type, identity_type, external_id),
  KEY idx_platform_id (platform_id)
) COMMENT='源系统身份到平台身份映射（个人级精确映射为主）';
```

> 个人级映射的落地配套（2026-12-23 已落地）：连接器拉取 ACL 时通过 `collect_identities()` 上报源端成员，
> 编排器 `_fetch_via_registry` 统一调 `upsert_external_identities()` 落库：仅 `identity_type=user` 且平台
> `sys_user.status='active'` 时按邮箱（小写比较）优先、手机号次之做**唯一命中**自动匹配（`auto_matched=1`），
> 命中不唯一或未命中一律 `platform_id=NULL`（fail-closed）；组身份不自动匹配，留人工维护。
> **不覆盖人工映射**：已存在记录（含管理员人工设置或待核对）只刷新 `display_name/updated_at`，仅当原
> `platform_id IS NULL` 时才尝试回填。管理端核对界面沿用 `/rag/identity-mappings`。

> 注意：dev 库历史未跑 Flyway（见此前缺列 500 的教训），本迁移上线时需同时提供幂等的手工 DDL 或先对齐 schema 基线。

---

## 8. 接入一个新源的步骤（规划示例，以钉钉为例）

> 规划示例（2026-12-29 代码校准）：钉钉连接器当前未实现，下文以钉钉为样例演示新源接入的通用范式；步骤中的 `DingTalkDescriptor`、`app/worker/sync/dingtalk_connector.py` 等均为待办设计，仓库内不存在对应文件。

1. Java：新增 `DingTalkDescriptor implements ConnectorDescriptor`，声明 type/configSchema/capabilities/加密与脱敏逻辑，`@Component` 或 SPI 注册。
2. Python：新增 `app/worker/sync/dingtalk_connector.py`，继承 `BaseConnector` 实现 authenticate/discover/fetch/fetch_acl；
   有真实源端权限的源同时实现 `collect_identities()` 上报协作者（`SourceIdentity`，带 email/mobile 可自动匹配）；
   ACL 拉取失败抛 `ConnectorAclError`（不得静默返回 inherit），管理员可用配置 `aclPullEnabled=false` 显式回退。
3. 适配器：在 `adapters.py` 注册一个 `BaseConnector` 子类，`fetch` 用 `fetch_acl_or_config()` 而非直接 `fetch_acl()`，
   并在 `collect_identities` 中返回拉取时缓存的源端身份（既有 `FeishuConnectorAdapter`/`ConfluenceConnectorAdapter` 可照抄）。
4. 前端：无需改动——数据源类型下拉和表单由 `/rag/datasources/connectors` 的 schema 动态生成。
5. 权限：`external_identity_map` 的映射由同步自动上报 + 自动匹配落库（见 §7），管理员只需核对未命中/待复核项；
   组映射（`identity_type=group`）仍需人工维护。
6. 测试：跑连接器契约测试（见 §10），确认 discover/fetch/acl/身份上报/删除对账五条通路；ACL 拉取测试用 `httpx.MockTransport` 注入 mock HTTP（无需真实凭据）。

**主线代码改动量：0。** 这就是抽象层要达成的效果。

---

## 9. 兼容性与迁移

- 既有三类源（feishu/confluence/url_import）先改造成新接口实现，行为保持不变，用契约测试锁定。
- `SourceType` 枚举值不删不改，新增走注册表；老数据 `source_type` 字段原样有效。
- `SyncItem` 新增 `acl` 字段带默认值，所有既有调用方无需修改。
- `config_json` 老格式兼容：`toPublicConfig`/`toExecutionConfig` 对新老字段都做存在性判断。

---

## 10. 测试策略

1. **契约测试**（每个连接器必跑）：`discover` 返回合法 refs + cursor；`fetch` 产出合法 SyncItem；`fetch_acl` 在能力声明时返回合法 ACL；删除对账能识别源端删除。
2. **注册表测试**：Spring Bean + SPI 双发现、同名冲突策略、坏扩展文件隔离、`describe()` 来源标注。
3. **安全测试**（强制）：
   - ACL fail-closed：声明 ACL 能力的源，字段缺失/解析失败时检索结果为空；
   - deny 优先于 allow；
   - 外部身份映射失败不越权；
   - 管理端列表不泄露无权限文档标题。
4. **端到端**：新增一个"测试连接器"跑通 create→triggerSync→入库→检索→删除对账全链路。

---

## 11. 分阶段落地

| 阶段 | 内容 | 交付判据 | 状态 |
|---|---|---|---|
| P0 | Java `ConnectorDescriptor`/`Capability`/`ConfigField` + `ConnectorRegistry`（委托 ExtensionRegistry）；Python `BaseConnector`（SyncItem/Acl/Discovery）+ `ConnectorRegistry`（目录发现）；SyncItem 加 ACL | 注册表单测通过 | ✅ 已完成 2026-12-18 |
| P1 | 三个既有源（飞书/Confluence/URL）实现 Adapter 接入新契约；`SyncOrchestrator` 用注册表替代 if/else 硬编码，删除旧分支 | 契约测试 + Python 全量 516 例全绿，行为不变 | ✅ 已完成 2026-12-18 |
| P2 | 管理端 `GET /rag/data-sources/connectors` 暴露类型与 Schema；前端动态表单；`DataSourceConfigCodec` 改薄壳委托；Java 内置 descriptor 落地；SyncItem/SyncCursor 对齐 WeKnora | 前端零改配置新源验证通过 | ✅ 已完成 2026-12-18 |
| P3 | 文档级 ACL：DB 字段（`acl_json`/`external_identity_map`）+ **个人级身份映射（主）+ 组级补充** + 检索过滤 + fail-closed + 映射核对界面 | 安全测试全绿，审计留痕 | ✅ 已完成 2026-12-18 |
| P4 | 资源目录 `ListResources(parentID)` 层级懒加载 + `FetchStream/Checkpoint` 流式断点续传（参照 WeKnora，大站点源接入时必需） | 增量同步 E2E 通过 | 待实施 |
| P5 | 用钉钉或 Notion 做"零主线改动"验证 | 新增源不改主线代码即上线 | 待实施 |

> P3 与 P1 同批优先，不能把 ACL 拖到最后。

### P0/P1 落地实证（2026-12-18）

**新增文件**
- Java：`application/datasource/spi/{ConnectorDescriptor, Capability, ConfigField}.java`、`application/datasource/ConnectorRegistry.java`、单测 `ConnectorRegistryTest.java`
- Python：`app/worker/sync/{base_connector, connector_registry, adapters}.py`、单测 `tests/test_connector_registry.py`

**改造**
- Python `sync_orchestrator.py`：新增 `_registry()`/`_fetch_via_registry()`/`_sync_item_to_payload()`，run_sync 拉取段改为注册表调度；删除三个 `_fetch_via_*` 硬编码方法与 `_connector_sync_items` 死代码
- 三个既有连接器各自重复的本地 `SyncItem` 定义统一为从 `base_connector` 导入（新定义为旧定义的超集，字段向下兼容）
- 两个白盒测试由 mock 私有 `_fetch_via_*` 改为 mock 注册表 adapter（新契约注入点）

**验证**：Java 全模块 `test-compile` 通过、`ConnectorRegistryTest` 5 例全绿；Python 全量 `516 passed, 0 failed`；默认注册表实测发现 `['confluence','feishu','url_import']` 三个内置连接器。

> 说明：P0/P1 建立了 ACL 契约透传（SyncItem.acl → 入库 dict 的 `acl` 字段），但**文档级 ACL 真正落库与检索过滤在 P3**；当前 `acl` 字段尚未写入 `kb_item`，检索行为不变。

### P2/P3 落地实证（2026-12-18）

**P2：Schema 驱动 + 契约对齐**
- Java 新增三个内置 descriptor（`builtin/{Feishu,Confluence,UrlImport}ConnectorDescriptor`），
  `DataSourceConfigCodec` 改为薄壳委托 descriptor；`ConnectorDescriptor` 加 `normalizeConfig` 钩子；
  凭据加密逻辑抽取为公共 `CredentialSealer`。
- 管理端新增 `GET /rag/data-sources/connectors`（类型/名称/Schema/能力），前端数据源表单改为
  "内置三源保留高级表单 + 新源按 configSchema 动态渲染"，新源接入前端零改动。
- 参照 WeKnora 校准：`SyncItem` 补齐 `external_id/updated_at/is_deleted/content_type/metadata` 等字段，
  新增结构化 `SyncCursor(last_sync_time/connector_cursor/last_schema_hash)`；新字段均有默认值，向后兼容。

**P3：文档级 ACL（自研，WeKnora 无对应能力）**
- DB：`V1.68.0` 迁移（`kb_data_source.sync_cursor`、`kb_item.acl_json`、`external_identity_map`），
  dev 库已执行幂等 DDL 并验证列/表存在。
- Python：`upsert_sync_item` 把 `acl` 规范写入 `acl_json`（无 ACL 写 inherit，非法 mode 回落 inherit 不 fail-open）。
- Java：`SourceAclFilter` 挂到 `SearchUseCase`/`AskUseCase`，在平台显式 ACL 之后叠加源端 ACL；
  deny 优先（个人+组）、外部 ID 经 `external_identity_map` 映射、未映射/解析失败一律 fail-closed、
  管理员放行。管理端 `/rag/identity-mappings` 提供映射核对（列表/修正/删除），前端数据源页内抽屉。
- **当前边界（如实记录）**：三个内置源（飞书单文档/Confluence 单页/URL）的 `fetch_acl` 均返回
  `Acl(mode="inherit")`，即"继承 KB 可见范围"，没有真实源端 ACL 可继承。
  因此 fail-closed 链路已就位且有安全测试锁定，但只有接入**带真实 ACL 的源**（如共享盘/飞书云盘）
  时才会产生 restricted 文档并触发过滤。自动匹配（邮箱/手机号 → platform_id）也需等这类源带入
  源端身份后才有输入；届时按 `auto_matched=1` 标记待复核。

**验证**：Java 安全测试 `SourceAclFilterTest` 9 例（deny 优先/个人 allow/组 allow/未映射 fail-closed/
解析失败 fail-closed/管理员放行/混合命中）全绿；`DataSourceConfigCodecTest`、`ConnectorRegistryTest`、
`DataSourceUseCaseTest`、`DataSourceControllerTest` 通过；Python 全量 **525 passed, 0 failed**；
前端构建通过。

### 2026-12-23 增量落地：真实源端 ACL 拉取 + 身份上报自动匹配 + SourceType 开放化

**背景**：P3 落地时三个内置源的 `fetch_acl` 均为 `Acl(mode="inherit")` 占位，`Capability.ACL`
声明与实现不符；本轮按飞书/Confluence 官方 API 补齐真实拉取（无法实测，以 mock HTTP 单测锁定契约），
并同步把扩展点补齐，让后续新源只实现契约即可接入。

**Python 连接器契约扩展（`base_connector.py`）**
- `SourceIdentity`（`source_type/identity_type/external_id/display_name/email/mobile`，规范化 + `valid` + `to_record()`）；
- `ConnectorAclError(source_type, source_ref, reason)`：ACL 拉取失败**必须抛出**，禁止静默降级为 inherit；
- `BaseConnector.acl_pull_enabled`（配置 `aclPullEnabled`，兼容布尔/字符串 false）与
  `fetch_acl_or_config()`（开关为假时显式返回 inherit）；
- `BaseConnector.collect_identities(source_refs)` 默认返回 `[]`。

**飞书真实 ACL（`feishu_connector.py`）**
- HTTP 客户端由懒加载 aiohttp 改为项目已声明的 `httpx.AsyncClient`，构造器可注入 `httpx.MockTransport`；
- `GET /drive/v1/permissions/{token}/members?type=&fields=name,type`（成员列表，兼容 `has_more/page_token`）
  + `GET /drive/v1/permissions/{token}/public?type=`（链接分享设置）；
- 映射：`anyone_readable/anyone_editable → public`；`tenant_*/partner_tenant_* → inherit`；
  `closed`/缺失/未知 → `restricted` + allow 白名单（名单空也保持 restricted）；
  成员类型 `user/chat/department/group/wiki_space_member` → user/group，类型缺失按 `member_type` 与 ID 前缀推断；
- 应用无文档授权（403 `1063002` 等）明确失败不静默；`docType` 由配置传入（默认 `docx`）。

**Confluence 真实限制（`confluence_connector.py`）**
- 优先 `GET /rest/api/content/{id}/restriction/relevantViewRestrictions`（直接+继承视图限制，规避
  Server/DC 子页继承父页限制时 byOperation 返回空的问题）；404/405 回落
  `GET /rest/api/content/{id}/restriction/byOperation/read`；其余状态码原样失败；
- 翻页按容器 `{start,limit,size}` 推进并做去重/防死循环；用户外部 ID 依次取 `accountId/userKey/username`，
  组取 `name`；空结果 → `inherit`，非空 → `restricted` + allow 名单。

**适配器与编排接线**
- `FeishuConnectorAdapter` / `ConfluenceConnectorAdapter` 新增 `_IdentityCacheMixin` 缓存本次拉取见到的身份；
  `fetch` 改调 `fetch_acl_or_config`；`collect_identities` 返回缓存；
- `SyncOrchestrator._fetch_via_registry` 在拉取后统一调 `_report_identities()`：只认 `BaseConnector` 实例、
  数据库未实现 `upsert_external_identities` 时静默跳过、**身份上报异常只记日志不阻断文档同步**。

**身份映射自动匹配（`mysql_client.upsert_external_identities`）**
- 内存模式与 DB 模式行为一致：`sys_user.status='active'` 且 `identity_type=user` 时按邮箱（小写）优先、
  手机号次之做唯一命中匹配；group 不自动匹配；未命中/冲突写 `platform_id=NULL`；
- **不覆盖人工映射**：已存在记录只刷新 `display_name/updated_at`，仅原 `platform_id IS NULL` 时尝试回填
  （回归断言：人工映射 `platform_id=999,auto_matched=0` 在 DB 模式下 UPDATE 语句不含 `platform_id`）。

**Java 控制面配置透传与 SourceType 开放化**
- `ConfigField` 新增 `bool()`/`number()` 工厂；飞书 descriptor 新增 `docType`（select）与 `aclPullEnabled`（boolean）
  schema、`normalizeConfig` 归一化字符串布尔、`toExecutionConfig` 白名单透传；Confluence 新增 `aclPullEnabled` 同样处理；
- 三个实体（`DataSourceEntity/KnowledgeItemEntity/TaskEntity`）`sourceType` 改 `String` 并保留 `setSourceType(SourceType)`
  重载；仓储新增 String 主签名 + `SourceType` 兼容重载；`DataSourceUseCase.create()` 以注册表校验为主；
  `ApiPushUseCase`/`SourceAclFilter`/转换器/调度器等调用点同步去掉枚举假设；
- 既有 Java 单测中绑定旧 `SourceType` 重载的 Mockito stub 已改为字符串匹配，`saveTask` 新增重载导致的
  `any()` 二义性已用 `anyString()`/`eq(SourceType.UPLOAD)` 显式消歧。

**验证**
- Python 新增 `tests/test_connector_acl_pull.py`（17 例：飞书/Confluence mock HTTP、错误码必须抛错、开关回退、
  适配器身份缓存）与 `tests/test_external_identity_upsert.py`（14 例：自动匹配/不覆盖人工/内存与 DB 双路径/编排器上报钩子）；
  连接器相关回归 45 passed；全量 618 例中 617 passed，唯一失败为既有的
  `test_task_state_machine.py::test_task_consumer_does_not_fail_on_immediate_post_claim_heartbeat_gap`
  （任务耗时 98s 超过 Redis 锁 TTL 被误判丢所有权，与本轮改动无关，本地网络/耗时环境所致）。
- Java：全模块 `mvn -o test-compile` 通过；相关 12 个测试类 85 例全绿；新增 `CustomConnectorSourceTypeTest` 5 例
  （自定义 type 建数据源不落枚举、`aclPullEnabled/docType` 透传与规范化）。

**当前边界（如实记录）**
- 真实源端 ACL 拉取**未经真实飞书/Confluence 租户实测**，仅按官方 API 文档实现并以 mock HTTP 锁定；
  真实接入时需核对：飞书应用需被添加为文档协作者（否则 403）、`docType` 与实际资源匹配、Confluence
  token 是否有读取限制权限、`relevantViewRestrictions` 在目标版本是否可用（不可用自动回落 byOperation）。
- 群组/部门身份不自动匹配平台用户，仍需管理员在 `/rag/identity-mappings` 维护。

### 2026-12-29 增量：源端 ACL 周期全量重拉（替代事件级反向探测）

**设计取舍**：不支持/不做昂贵的源端事件级反向权限探测（源端普遍不提供可靠的事件回调，逐条反查成本高）；采用**周期性全量重拉源端 ACL 更新快照**，最迟一个周期（默认 300s）生效。

- **调度控制面（Java）**：`AclRefreshScheduler` 复用 Spring `@Scheduled`，按 `rag.datasource.acl-refresh.interval-ms`（默认 `300000`，可用环境变量 `RAG_DATASOURCE_ACL_REFRESH_INTERVAL_MS` 覆盖）扫描 `status=active` 且连接器声明 `Capability.ACL` 的数据源；`rag.datasource.acl-refresh.enabled` 默认 `true`，`initial-delay-ms` 默认 `30000`，`batch-size` 默认 `50`。Redis `SET NX EX` 按数据源维度抢占（多实例去重，Redis 不可用降级为仅 DB 防重叠），最近运行记录仍为 `accepted/processing` 时跳过防重叠。
- **执行面（Python）**：`DataSourceUseCase.triggerAclRefresh(sourceId)` 创建 `SYNC` 任务（payload `aclOnly=true`、`operation=acl_refresh`），`SyncOrchestrator.run_acl_refresh` 逐文档调用 `connector.fetch_acl_or_config(source_ref)`，仅回灌 `kb_item.acl_json`，不重拉正文、不派生解析/分块/索引任务；结果计数 `refreshedCount/unchangedCount/failedCount` 由 Java `KnowledgeItemTaskCallbackUseCase` 映射写入 `SourceSyncRun` 既有进度字段：`totalItems=totalItems`、`syncedCount=refreshedCount+unchangedCount`、`updatedCount=refreshedCount`、`unchangedCount`/`failedCount` 同名写入，`createdCount=deletedCount=followupTaskCount=0`；`resultSummaryJson` 追加 `operation=acl_refresh` 与 `refreshedCount`（不落 `refreshedRefs`）。
- **Fail-closed**：单文档 ACL 拉取抛 `ConnectorAclError` 或任意异常时**保留旧 `acl_json` 快照、不写库、不放宽**；若旧快照为 `restricted`，检索继续按旧受限名单过滤，绝不回落 `inherit/public`。只有源端本次成功返回且与旧快照不同才更新；检索侧既有 `SourceAclFilter` fail-closed 逻辑不变。
- **记录边界**：未做源端事件级反向探测，权限变化最迟在下一轮全量重拉后生效；ACL 重拉数量复用 `SourceSyncRun` 既有进度字段并通过 `resultSummaryJson.operation=acl_refresh` 与普通同步区分，前端同步历史对 ACL 批次标记「ACL 刷新」并按「总/刷新/未变/失败」展示，普通同步统计口径不变。

---

## 12. 风险与权衡

- **双注册表的 type 漂移**：Java 与 Python 的 type 字符串可能不一致。缓解：`GET /rag/datasources/connectors` 与控制面注册来源对齐，执行面启动时打印 `describe()` 到日志，E2E 校验两端一致的 type 集合。
- **SPI jar 分发复杂度**：外部 jar 要挂载 classpath。**已定缓解**：优先用 `extensions/connectors/` 目录 Python 扩展（无需编译即可接入拉取/归一化逻辑）；Java descriptor 只在需要动态配置 Schema 或自定义凭据加密时才必需，绝大多数源通过通用 schema 配置即可零 Java 改动接入。
- **个人级 ACL 身份映射的运营成本**：逐个映射外部用户到平台用户需要维护，全量个人级比组级繁重。**已定取舍**：接受这份成本以换取权限正确性（不做分期），用两项措施摊薄——① 连接器拿到邮箱/手机号时按平台用户自动匹配并标记待复核，管理员只核对异常项；② 组映射作为批量补充，覆盖"整个部门可见"的大面积授权，个人映射只处理例外。未映射项全部 fail-closed，宁可暂时不可见也不误开放。
- **fail-closed 的可用性代价**：ACL 解析异常会导致文档不可见。这是**有意的安全取舍**——宁可暂时不可见，不可误开放；通过审计日志让运维快速定位。

---

## 附录：涉及文件清单

**新增（Java）**
- `application/datasource/spi/ConnectorDescriptor.java`
- `application/datasource/ConnectorRegistry.java`（委托 `ExtensionRegistry`）
- `application/datasource/ConfigField.java` / `Capability.java`
- `controller/DataSourceController.java`（`GET /rag/data-sources/connectors` 动态类型与 schema 下拉；2026-12-29 代码校准：代码中不存在独立的 `ConnectorController`）

**新增（Python）**
- `app/worker/sync/base_connector.py`（SyncItem/Acl/SyncCursor/Discovery/SourceIdentity/ConnectorAclError 统一契约）
- `app/worker/sync/connector_registry.py`

**改造**
- `SourceType.java`（保留为内置类型常量；落库/查询改字符串，不再作为硬边界）
- `DataSourceConfigCodec.java`（薄壳委托）
- `DataSourceUseCase.java`（用 registry 校验与委托）
- `sync_orchestrator.py`（用 registry 替代 if/else，传 cursor/ACL）
- `mysql_client.py::upsert_sync_item`（写 acl_json）
- `SearchPermissionFilterService.java`（文档级 ACL 过滤）
- `feishu_connector.py` / `confluence_connector.py` / `web_url_connector.py`（实现新接口）
- 前端数据源管理页（动态 schema 表单）
- 单测：`tests/test_connector_acl_pull.py`、`tests/test_external_identity_upsert.py`、`CustomConnectorSourceTypeTest.java`

**迁移**：`V1.68.0__add_connector_acl_and_cursor.sql`（含手工幂等 DDL 兜底）
