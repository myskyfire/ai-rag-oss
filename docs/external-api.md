# RAG 平台对外 API 总览

> **这是接入方（不通过 Web UI、纯 API 调用）使用本平台的唯一入口文档。**
> 本文给出能力全景、鉴权方式、端点速查表与分册导航；每个接口的请求/响应细节见对应分册。
> 所有内容以源码为准（Controller 映射 + 拦截器配置），持续同步。

## 1. 文档信息

| 项 | 说明 |
|---|---|
| 适用对象 | 业务系统、Agent/数字员工平台、MCP 客户端、运维自动化脚本等**非浏览器**调用方 |
| 权威源 | `docs/` 目录；`ai-rag-doc/` 下的同名"对外版"已废弃，一律以 `docs/` 为准 |
| 接口风格 | HTTP REST（JSON / multipart）+ MCP（Streamable HTTP）；统一响应包装 `ApiResponse` |
| 基础路径 | HTTP：`/ai-rag-service-java`（context-path）；MCP：`/ai-rag-service-java/mcp` |
| 同步原则 | 接口以 `ai-rag-web/.../controller/*Controller.java` 的 `@RequestMapping` 为准；鉴权以 `WebMvcConfig` / `SaTokenConfig` / `CrossSystemAuthInterceptor` 为准 |

## 2. 鉴权：三种接入方式

平台有三种对外鉴权通道，**按调用方类型选择，不可混用**：

| 通道 | 适用调用方 | 凭据 | 覆盖端点 | 详情 |
|---|---|---|---|---|
| **跨系统 Service Token** | 业务系统、数字员工平台、服务端集成 | `clientId/clientSecret` 换 JWT，`Authorization: Bearer <token>` | 绝大多数 `/rag/**`（`/rag/auth/**`、`/rag/api-push/**` 除外） | [HTTP API §2.3](http-api.md) · [Token 换取与 claims](#21-service-token-换取端点) |
| **API Key** | 外部业务系统向知识库推送数据 | `X-API-Key: <key>`（需 `api:push` scope） | `/rag/api-push/**` | [结构化数据推送](prd-source-http.md) · [API Key 最小权限设计](<../ai-rag-doc/RAG API Key 最小权限接入设计方案.md>) |
| **Sa-Token 会话** | Web UI（登录态 Cookie/Token） | 账号密码登录 | UI 走的全部端点 | 不在本文范围（接入方用前两种） |

> **MCP 特殊**：`/mcp/**` 走**跨系统 Service Token**，且 **fail-closed**——无身份、解析失败、验签异常一律 401（`rag.cross-system.mcp-auth-required=true` 默认开启）。见 [MCP API](mcp-api.md)。
>
> **数字员工 / 双主体身份**：接入方按中台契约把 `actorType/actorId/delegationMode` 放进换取 token 的配置声明（`externalIdentities`），调用方**不可自报 actor**。身份由接入方（数字员工管理平台等）颁发与治理，中台只消费可信声明做隔离与审计。见 [MCP API §2.4](mcp-api.md)。

### 2.1 Service Token 换取端点

```http
POST /ai-rag-service-java/rag/auth/service-token/exchange
Content-Type: application/json

{ "clientId": "<平台分配>", "clientSecret": "<平台分配>", "externalUserId": "<接入方的具体用户ID>" }
```

- `internalUserId` 由平台**权威解析**，调用方不能提供、也不能自报。
- **默认关闭**，外部程序接入前须完成三步配置（缺一不可）：
  1. 开启换取端点：`.env` 设 `RAG_SERVICE_TOKEN_EXCHANGE_ENABLED=true`（映射 `rag.cross-system.service-token-exchange-enabled`）。
  2. 配置 HS256 验签密钥：`.env` 设 `RAG_CROSS_JWT_SECRET=<强随机值>`（映射 `rag.cross-system.jwt-secret`）。未配置时 JWT 签出/校验均不可用。
  3. 登记准入系统：在「系统管理 → 接入应用」注册应用、拿到 `clientId/clientSecret`，并映射外部用户与 scopes；也可用 `rag.cross-system.systems[n]` 静态配置（DB 优先、properties 回退）。
- 默认有效期 300 秒；JWT 含 `subject` / `actor` / `scope`（`kb:<id>`）/ `keyId` / `tokenType=svc-short` / `iat/nbf/exp`。
- 换取后调用普通接口：`Authorization: Bearer <token>`。
- 绑定 `keyId` 的 token，若对应 API Key 被撤销或过期，验签时即失效（key 生命周期贯通）。

## 3. 能力全景与端点速查

> 下表为**接入方全量**端点（`/rag/**` + `/mcp/**`）。`/internal/**` 为平台内部回调，**不对外开放**；纯管理后台 UI 端点已标注，接入方一般无需调用。
> `{base}` = `/ai-rag-service-java`。

### 3.1 检索与问答（核心）

| 方法 | 路径 | 用途 | 分册 |
|---|---|---|---|
| POST | `{base}/rag/search` | 语义/关键词/混合检索（支持 metadata 过滤、权限过滤） | [HTTP API §3.1](http-api.md) |
| POST | `{base}/rag/ask` | 同步问答（带引用溯源） | [HTTP API §3.2](http-api.md) |
| GET | `{base}/rag/ask/stream` | 流式问答（SSE） | [HTTP API §3.2](http-api.md) |
| POST | `{base}/rag/qa/ask` | 问答（异步队列模式） | [HTTP API](http-api.md) |
| POST | `{base}/rag/qa/reply` | 取问答回复（用户级隔离校验） | [HTTP API](http-api.md) |
| POST | `{base}/rag/qa/process` | 立即处理待处理问答 | [HTTP API](http-api.md) |
| GET | `{base}/rag/ask/{queryLogId}/provenance` | 答案溯源（证据片段） | [HTTP API](http-api.md) |
| GET | `{base}/rag/ask/{queryLogId}/diagnostics` | 问答诊断 | [HTTP API](http-api.md) |
| GET | `{base}/rag/ask/diagnostics/compare` | 问答诊断对比 | [HTTP API](http-api.md) |
| POST | `{base}/rag/feedback` | 运营反馈（点赞/点踩/纠错） | [HTTP API](http-api.md) |
| MCP | `/mcp` | `rag_search` / `rag_ask` / `rag_get_reply` 等工具 | [MCP API](mcp-api.md) |

### 3.2 知识库管理

| 方法 | 路径 | 用途 |
|---|---|---|
| GET / POST | `{base}/rag/kbs` | 知识库列表 / 创建 |
| GET / PUT / DELETE | `{base}/rag/kbs/{kbId}` | 知识库详情 / 更新 / 删除（按 ID） |
| GET / PUT / DELETE | `{base}/rag/kbs/by-code/{code}` | **推荐** 按 code 定位（全局唯一，创建后不可改） |
| GET / PUT | `{base}/rag/kbs/{kbId}/config` | 知识库配置读写 |
| GET / POST / DELETE | `{base}/rag/kbs/{kbId}/members` | 成员管理（UI 为主） |
| POST | `{base}/rag/kbs/folders` | 创建平台级文件夹 |
| GET | `{base}/rag/kbs/{kbId}/paths` | 知识库文件夹面包屑 |
| GET | `{base}/rag/kbs/{kbId}/graph` | 知识图谱可视化数据 |
| GET | `{base}/rag/kbs/{kbId}/relationship-sources` | 声明式关系来源登记 / 查询历史 |
| POST | `{base}/rag/kbs/{kbId}/relationship-sources/validate` | 预校验关系 manifest（不写入） |
| POST | `{base}/rag/kbs/{kbId}/relationship-sources/sync` | 同步关系 manifest（支持 dry-run） |
| POST | `{base}/rag/kbs/{kbId}/relationship-sources/{sourceId}/rerun` | 按受控快照重放来源 |
| GET / POST / PUT / DELETE | `{base}/rag/kbs/{kbId}/tags` | 知识库标签集合 |

### 3.3 知识对象（文档）管理

| 方法 | 路径 | 用途 |
|---|---|---|
| GET / POST | `{base}/rag/items` | 知识对象列表 / 创建（文本或文件） |
| GET / PUT / DELETE | `{base}/rag/items/{itemId}` | 详情 / 更新 / 删除 |
| GET | `{base}/rag/items/{itemId}/chunks` | 分块列表 |
| PUT / DELETE | `{base}/rag/items/{itemId}/chunks/{chunkId}` | 分块编辑 / 删除 |
| GET | `{base}/rag/items/{itemId}/chunks/{chunkId}/revisions` | 分块修订历史 |
| POST | `{base}/rag/items/{itemId}/chunks/{chunkId}/rollback/{revisionId}` | 分块回滚 |
| POST | `{base}/rag/items/{itemId}/reindex` | 重建索引 |
| POST | `{base}/rag/items/reparse` | 按 KB 批量重解析 |
| POST | `{base}/rag/items/check-duplicate` | 上传前 MD5 重复预检 |
| POST | `{base}/rag/items/import-url` | 导入公开 URL（服务端受控抓取） |
| POST | `{base}/rag/import-previews/*` | 导入预览（file/text/url + commit） |
| GET | `{base}/rag/items/{itemId}/versions` | 版本列表（其余版本操作见下） |
| POST | `{base}/rag/items/{itemId}/versions/{versionNo}/cancel-schedule` | 取消未到点的定时生效排期（作者/管理员） |
| POST | `{base}/rag/items/{itemId}/rollback` | 回滚到历史版本 |
| POST | `{base}/rag/items/{itemId}/archive` / `restore` | 归档 / 恢复 |
| POST | `{base}/rag/items/folders` | 创建知识库内文件夹 |
| GET | `{base}/rag/items/{itemId}/paths` | 文件夹面包屑 |
| PUT | `{base}/rag/items/{itemId}/move` / `rename` | 移动 / 重命名 |

> **新版本定时生效**：文件替换 `PUT /rag/items/{itemId}`（multipart）与 API 文本更新支持 `effectiveAt`（格式 `yyyy-MM-dd HH:mm:ss`，必须严格晚于当前时刻，仅作者/管理员可设）。设置后新版本先入库但不生效，到点由调度器自动翻转 `is_effective`；到点前旧版本继续服务。见 [HTTP API §3.9](http-api.md)。

### 3.4 结构化数据推送（外部系统对接）

| 方法 | 路径 | 用途 | 鉴权 | 分册 |
|---|---|---|---|---|
| POST | `{base}/rag/api-push/{sourceId}/items` | 通用知识条目推送 | `X-API-Key`（`api:push`） | [HTTP API](http-api.md) |
| POST | `{base}/rag/upstream/kbs/{kbCode}/structured-sources/publish` | PRD 结构化数据发布 | 跨系统 Token + KB 授权 | [PRD 接入说明](prd-source-http.md) |
| POST / DELETE | `{base}/rag/upstream/grants/{id}/enabled` · `/{id}` | 发布授权启停 / 撤销（管理） | 跨系统 Token | [PRD 接入说明](prd-source-http.md) |

### 3.5 FAQ 与图谱

| 方法 | 路径 | 用途 | 分册 |
|---|---|---|---|
| GET / POST | `{base}/rag/faqs` | FAQ 列表 / 新增 | [FAQ API](faq-api.md) |
| GET / PUT / DELETE | `{base}/rag/faqs/{faqId}` | FAQ 详情 / 更新 / 删除 | [FAQ API](faq-api.md) |
| POST | `{base}/rag/faqs/batch-import` | 批量导入 FAQ（请求体为 FAQ 对象 JSON 数组） | [FAQ API](faq-api.md) |
| POST | `{base}/rag/faqs/suggest-negatives` · `suggest-aliases` | 反例/别名建议 | [FAQ API](faq-api.md) |
| GET | `{base}/rag/faq-generated-questions` | FAQ 生成问题列表 | [FAQ API](faq-api.md) |
| POST | `{base}/rag/graph-query` | 通用图分析查询 | [HTTP API §2.1.3](http-api.md) |

### 3.6 元数据 / 系统 / 导出 / 任务

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `{base}/rag/metadata/capabilities` | 平台能力声明（可配置字段、枚举等） |
| GET | `{base}/rag/system/models` · `presets` · `search-stats` · `search-quality` | 模型/预设/检索统计 |
| GET / POST | `{base}/rag/system/dynamic-config` | 动态配置读写 |
| GET | `{base}/rag/system/team-storage-quotas` · `quota-usage` · `retention-policy` | 存储配额 / 用量 / 留存策略 |
| POST | `{base}/rag/system/retention-run` | 触发留存清理 |
| GET | `{base}/rag/export` | 知识导出 |
| GET | `{base}/rag/tasks/{taskCode}` · `/documents/{itemId}/progress` | 异步任务状态 / 文档处理进度 |

### 3.7 评测（质量闭环）

| 方法 | 路径 | 用途 |
|---|---|---|
| GET / POST | `{base}/rag/eval/datasets` | 评测集列表 / 创建 |
| GET | `{base}/rag/eval/datasets/{id}` · `/cases` | 评测集详情 / 用例 |
| GET / POST | `{base}/rag/eval/tasks` | 评测任务列表 / 创建 |
| GET | `{base}/rag/eval/tasks/{id}/results` | 评测结果 |
| GET | `{base}/rag/eval/tasks/{id}/compare-baseline` | 与基线对比 |
| GET | `{base}/rag/eval/tasks/{taskId}/gate-verdict` | 门禁结论（只上报不阻断） |

> 评测有 `id` / `anchor` / `answer` 三种模式，answer 模式用独立 judge 做忠实度/相关度评估。见 [评测指南](evaluation-guide.md)。

### 3.8 Webhook（平台主动回调）

| 方法 | 路径 | 用途 |
|---|---|---|
| GET / POST | `{base}/rag/webhook/subscriptions` | 订阅列表 / 创建 |
| PUT / DELETE | `{base}/rag/webhook/subscriptions/{subscriptionId}` | 更新 / 删除订阅 |
| POST | `{base}/rag/webhook/subscriptions/{subscriptionId}/test` | 测试投递 |
| GET | `{base}/rag/webhook/dead-letters` · `event-types` | 死信 / 事件类型清单 |

> Webhook 是**平台向接入方发起的回调**，接入方需提供可公网访问的 HTTPS 端点并实现签名校验。见 [扩展体系](extension-guide.md)。

### 3.9 鉴权与身份管理

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `{base}/rag/auth/service-token/exchange` | 用 client 凭据换 Service Token |
| GET | `{base}/rag/auth/userinfo` | 当前身份信息 |
| DELETE | `{base}/rag/api-keys/{keyId}` | 撤销 API Key（撤销后绑定 token 立即失效） |

### 3.10 管理后台端点（接入方一般无需调用）

以下端点主要服务 Web UI 的审核/治理流程，接入方通常不调用；如确有集成需求，按跨系统 Token + 角色权限接入：

- 权限与审批：`/rag/acl-rules`、`/rag/acl-review`、`/rag/acl-approvals`、`/rag/acl-visibility`、`/rag/review`、`/rag/answer-review`、`/rag/faq-review`
- 反馈运营：`/rag/feedback/queue`、`/rag/feedback/batch-triage`、`/rag/feedback/{id}/convert-to-eval`
- 团队与协作：`/rag/teams`、`/rag/social`
- 模型/提示词/数据源配置：`/rag/models`、`/rag/prompts`、`/rag/data-sources`、`/rag/web-search`、`/rag/tuning`、`/rag/mcp-client`
- 通知与可观测：`/rag/notifications`、`/rag/ops/observability`、`/rag/audit-logs`

## 4. 通用约定

- **统一响应**：`ApiResponse<T>` = `{ code, message, data, traceId }`，`code="200"` 为成功；详见 [字段字典与错误码](api-fields-and-errors.md)。
- **分页**：`pageNo` / `pageSize` 入参，响应含 `total` / `list`。
- **ID 精度**：Snowflake ID 为大整数，前端/JS 用字符串传递避免精度丢失。
- **TraceId**：所有响应带 `traceId`，报障时提供该值。
- **上下文路径**：本文 `{base}` 默认为 `/ai-rag-service-java`，实际以部署配置 `server.servlet.context-path` 为准。

## 5. 分册导航

| 文档 | 内容 |
|---|---|
| [HTTP API](http-api.md) | HTTP REST 全量接口详情（检索、问答、KB、Item、FAQ、推送、定时生效等） |
| [MCP API](mcp-api.md) | MCP 协议工具清单、鉴权（fail-closed）、双主体身份、调用示例 |
| [MCP 客户端接入指南](mcp-client-guide.md) | Claude Desktop / Cursor / 自研 Agent 配置示例 |
| [FAQ API](faq-api.md) | FAQ 增删改查 |
| [结构化 PRD 来源接入](prd-source-http.md) | PRD 数据发布协议与授权配置 |
| [字段字典与错误码](api-fields-and-errors.md) | 接口字段含义、错误码对照 |
| [评测指南](evaluation-guide.md) | 评测模式与指标 |
| [扩展体系](extension-guide.md) | 二开、MCP Client、Webhook |
