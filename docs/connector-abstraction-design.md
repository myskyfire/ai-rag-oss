# Connector 抽象层设计方案（多源接入底座）

> 状态：P0/P1/P2/P3 已实施；P3 权限继承为本项目自研（WeKnora 无对应能力）。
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

- **`SyncItem` 统一格式**（目前定义在 `feishu_connector.py`）：`kb_id / source_type / source_ref / source_url / item_title / content_text / knowledge_type / parse_mode / ext_attrs`。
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
    ConfigField[] configSchema();        // 驱动前端动态表单 + 后端校验
    Set<Capability> capabilities();      // INCREMENTAL / ACL / DELETE_RECONCILE / WEBHOOK ...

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

    async def authenticate(self, config: dict) -> None: ...

    async def discover(self, config: dict, cursor: dict | None) -> Discovery:
        """返回本次变更清单：docs（新增/更新的 source_ref 列表）+ next_cursor + deleted_refs"""

    async def fetch(self, config: dict, source_ref: str) -> SyncItem:
        """拉取单个文档，归一化为 SyncItem；ACL 写进 item.acl"""

    async def fetch_acl(self, config: dict, source_ref: str) -> Acl:
        """capabilities 含 ACL 时实现；失败必须 fail-closed（拒绝访问），不得 fail-open"""
```

`ConnectorRegistry`（`app/worker/sync/connector_registry.py`）：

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
- 枚举里加一个 `CUSTOM("custom", "外部扩展")` 作为 UI 兜底，下拉选项由 `GET /rag/datasources/connectors` 动态返回（类比 `WebSearchProviderRegistry` 的动态下拉）；
- 已有枚举值继续工作，零迁移成本。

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

- `kb_data_source` 增 `sync_cursor` JSON 列（存放 `next_cursor`、水位时间等）；
- `syncOrchestrator` 把上次 cursor 传给 `discover(config, cursor)`，把返回的 `next_cursor` 写回；
- `syncScope=full` 时传 `cursor=null` 强制全量，`incremental` 时用上次游标；
- 无增量能力的连接器在 `capabilities` 里不含 `INCREMENTAL`，UI 层禁用地增量选项，避免假增量。

### 5.4 删除对账（复用既有）

`DataSourceUseCase.reconcileAfterSync(sourceId, currentRefs)` 已实现"DB 有、源端无 → 软删"。抽象层只需约定：

- `discover()` 返回 `currentRefs`（全量模式下为源端当前所有稳定 ID）；
- orchestrator 在成功批次末尾调用一次对账；
- `capabilities` 不含 `DELETE_RECONCILE` 的源跳过对账（如纯 webhook 推送型）。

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
       → reconcileAfterSync() 软删源端已删文档
       → 回写 source_sync_run 进度/计数/cursor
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
CREATE TABLE IF NOT EXISTS external_identity_map (
  id BIGINT NOT NULL AUTO_INCREMENT,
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

> 个人级映射的落地配套：连接器 discover 时若拿到源端邮箱/手机号，可先按平台用户的邮箱/手机号做**自动匹配**（`auto_matched=1`）并标记待复核，管理端提供映射列表的核对/修正界面；自动匹配失败或复核未通过的记录保持 `platform_id=NULL`，检索时 fail-closed。

> 注意：dev 库历史未跑 Flyway（见此前缺列 500 的教训），本迁移上线时需同时提供幂等的手工 DDL 或先对齐 schema 基线。

---

## 8. 接入一个新源的步骤（以钉钉为例）

1. Java：新增 `DingTalkDescriptor implements ConnectorDescriptor`，声明 type/configSchema/capabilities/加密与脱敏逻辑，`@Component` 或 SPI 注册。
2. Python：新增 `app/worker/sync/dingtalk_connector.py`，继承 `BaseConnector` 实现 authenticate/discover/fetch/fetch_acl。
3. 前端：无需改动——数据源类型下拉和表单由 `/rag/datasources/connectors` 的 schema 动态生成。
4. 权限（前端零改之外仍需一步运维配置）：在 `external_identity_map` 建立钉钉用户→平台用户（`identity_type=user`，主映射）与钉钉部门→平台组（`identity_type=group`，补充）的映射；自动匹配后由管理员核对。
5. 测试：跑连接器契约测试（见 §10），确认 discover/fetch/acl/删除对账四条通路。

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
- `controller/ConnectorController.java`（动态类型与 schema 下拉）

**新增（Python）**
- `app/worker/sync/base_connector.py`
- `app/worker/sync/connector_registry.py`
- `app/worker/sync/normalized_item.py`（SyncItem 规范定义 + Acl）

**改造**
- `SourceType.java`（降级为常量 + CUSTOM 兜底）
- `DataSourceConfigCodec.java`（薄壳委托）
- `DataSourceUseCase.java`（用 registry 校验与委托）
- `sync_orchestrator.py`（用 registry 替代 if/else，传 cursor/ACL）
- `mysql_client.py::upsert_sync_item`（写 acl_json）
- `SearchPermissionFilterService.java`（文档级 ACL 过滤）
- `feishu_connector.py` / `confluence_connector.py` / `web_url_connector.py`（实现新接口）
- 前端数据源管理页（动态 schema 表单）

**迁移**：`V1.68.0__add_connector_acl_and_cursor.sql`（含手工幂等 DDL 兜底）
