# RAG平台 HTTP 接口文档（对外）

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 文档名称 | RAG平台 HTTP 接口文档（对外） |
| 版本 | V1.11 |
| 日期 | 2026-12-24 |
| 适用范围 | 第三方系统通过 HTTP REST 接口调用 RAG 平台（检索、问答、知识库/知识对象管理、结构化推送、定时生效、评测、Webhook 等） |
| 总览 | [对外 API 总览](external-api.md)（接入方唯一入口，能力全景与鉴权说明） |
| 配套文档 | [MCP API 参考](mcp-api.md)、[MCP 客户端接入指南](mcp-client-guide.md)、[PRD 接入说明](prd-source-http.md)、[FAQ API](faq-api.md) |

> **接入提示**：想快速了解平台对外提供了哪些能力、如何鉴权、该用哪份文档，请先看 [对外 API 总览](external-api.md)。本文是 HTTP REST 接口的完整参考。

---

## 2. 前置说明

### 2.1 接口概览

对外 HTTP 接口提供**检索问答、知识库管理、知识对象管理、FAQ 管理**全套能力。仅平台运维接口（config/members/tasks/system/feedback 等）不在本文档范围。

| 接口 | 方法 | 说明 |
|---|---|---|
| `/ai-rag-service-java/rag/search` | POST | 语义检索 |
| `/ai-rag-service-java/rag/ask` | POST | 知识问答 |
| `/ai-rag-service-java/rag/ask/stream` | POST | SSE 流式问答（支持图文多图 / OCR；v1.10） |
| `/ai-rag-service-java/rag/graph-query` | POST | 通用图谱分析（只读；确认关系、参考线索与正文补充分区返回） |
| `/ai-rag-service-java/rag/graph-query/entities` | GET | 图谱实体名补全（只读；供预设问法选择实体，V1.11） |
| `/ai-rag-service-java/rag/kbs` | GET | 知识库列表（支持 parentId / kbCode 筛选） |
| `/ai-rag-service-java/rag/kbs` | POST | 创建知识库 |
| `/ai-rag-service-java/rag/kbs/{kbId}` | GET | 知识库详情（按 ID） |
| `/ai-rag-service-java/rag/kbs/{kbId}` | PUT | 更新知识库 |
| `/ai-rag-service-java/rag/kbs/{kbId}` | DELETE | 删除知识库 |
| `/ai-rag-service-java/rag/kbs/by-code/{code}` | GET | **推荐** 知识库详情（按 code） |
| `/ai-rag-service-java/rag/kbs/by-code/{code}` | PUT | 更新知识库（按 code） |
| `/ai-rag-service-java/rag/kbs/by-code/{code}` | DELETE | 删除知识库（按 code） |
| `/ai-rag-service-java/rag/kbs/folders` | POST | 创建平台级文件夹 |
| `/ai-rag-service-java/rag/kbs/{kbId}/paths` | GET | 知识库文件夹面包屑 |
| `/ai-rag-service-java/rag/kbs/{kbId}/graph` | GET | 知识库图谱可视化数据（默认自动抽取图；可显式筛选声明式关系图） |
| `/ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/validate` | POST | 预校验当前知识库声明式关系 manifest（不写入图） |
| `/ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/sync` | POST | 同步当前知识库声明式关系 manifest（支持 dry-run） |
| `/ai-rag-service-java/rag/kbs/{kbId}/relationship-sources` | GET | 查询已登记来源与同步历史（同步记录，不是异步任务） |
| `/ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/{sourceId}/rerun` | POST | 按服务端受控 manifest 快照重放已登记来源（支持 dry-run） |
| `/ai-rag-service-java/rag/kbs/by-code/{code}/paths` | GET | 知识库文件夹面包屑（按 code） |
| `/ai-rag-service-java/rag/items` | GET | 知识对象列表（支持 parentId / kbCode 筛选） |
| `/ai-rag-service-java/rag/items` | POST | 创建知识对象（文本/文件模式） |
| `/ai-rag-service-java/rag/items/{itemId}` | GET | 知识对象详情 |
| `/ai-rag-service-java/rag/items/{itemId}` | PUT | 更新知识对象 |
| `/ai-rag-service-java/rag/items/{itemId}/chunks` | GET | 知识对象分块列表 |
| `/ai-rag-service-java/rag/items/{itemId}/reindex` | POST | 重建索引 |
| `/ai-rag-service-java/rag/items/{itemId}/move` | PUT | **v1.8 新增** 移动知识对象到目标文件夹 |
| `/ai-rag-service-java/rag/items/{itemId}/rename` | PUT | **v1.8 新增** 重命名知识对象 |
| `/ai-rag-service-java/rag/items/{itemId}` | DELETE | **v1.8 新增** 删除知识对象 |
| `/ai-rag-service-java/rag/items/folders` | POST | 创建知识库内文件夹 |
| `/ai-rag-service-java/rag/items/{itemId}/paths` | GET | 文件夹面包屑 |
| `/ai-rag-service-java/rag/faqs` | GET | FAQ 列表（支持 kbId/productLine/faqCategory 筛选） |
| `/ai-rag-service-java/rag/faqs` | POST | 新增 FAQ |
| `/ai-rag-service-java/rag/faqs/batch-import` | POST | 批量导入 FAQ（请求体为 FAQ 对象 JSON 数组） |
| `/ai-rag-service-java/rag/faqs/{faqId}` | GET | FAQ 详情 |
| `/ai-rag-service-java/rag/faqs/{faqId}` | PUT | 更新 FAQ |
| `/ai-rag-service-java/rag/faqs/{faqId}` | DELETE | 删除 FAQ |

> **kbCode 规则**：kbCode 在知识库创建时指定，全局唯一，**创建后不可修改**。调用方通过 kbCode 定位知识库，无需维护 Snowflake ID。
>
> **端口口径**：容器内（dev profile / Dockerfile / docker-compose）Java 服务 8080、Python 服务 8000；本地裸跑（Java 无 profile、`python app/main.py`）均为 80。下文示例主机名 `your-rag-platform.com` 可按实际部署替换为对应端口地址。
> 
> **内部接口**（不在本文档范围）：`upstream/kbs/{kbId}/structured-sources/publish`（仅已登记跨系统调用方）、`config`、`members`、`tasks`、`feedback`、`system/models`、`system/presets`、`data-sources`（包括 `sync`、`sync-runs`、`sync-tasks`）、`auth`、`raw-content`、`versions`、`rollback`、`preview-chunks`、`replace-file`（文件替换）、`chunks-subresource`（分块编辑/删除）等管理 UI 专用端点。

### 2.1.1 查询知识库图谱

```http
GET /ai-rag-service-java/rag/kbs/{kbId}/graph?sourceKind=declared&sourceNamespace=points-prd
```

返回供图谱页面渲染的 `nodes` / `edges`。接口按当前调用方权限校验目标 KB；不会接受 Cypher、Neo4j 内部 ID 或数据库连接参数。

| 参数 | 类型 | 必填 | 默认值 | 白名单/说明 |
|---|---|---:|---|---|
| `kbId` | string | 是 | — | 路径中的知识库 ID。|
| `sourceKind` | string | 否 | `inferred` | 仅 `inferred`（既有 LLM 自动抽取图）、`declared`（来源声明图）、`all`（仅供可视化对比的带来源标记集合）可选；未传保持既有页面行为。`all` 不等同于 Graph Query 的分区结果，不能形成影响、历史或摘要结论。|
| `sourceNamespace` | string | 否 | — | 最长 64；仅 `declared` / `all` 生效，例如 `points-prd`。|

节点字段白名单：`id`、`name`、`type`、`description`、`source_kind`（`inferred` / `declared`）、`source_namespace`（declared 可用）、`external_id`（declared 可用）。边字段白名单：`source`、`target`、`relation`、`source_kind`、`source_namespace`。图服务异常或空图返回空 `nodes` / `edges`，不影响普通上传或检索。

### 2.1.2 管理声明式关系来源

```http
POST /ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/validate
POST /ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/sync?dryRun=false
GET  /ai-rag-service-java/rag/kbs/{kbId}/relationship-sources?sourceNamespace=points-prd&pageNo=1&pageSize=20
POST /ai-rag-service-java/rag/kbs/{kbId}/relationship-sources/{sourceId}/rerun?dryRun=false
```

适用于已在普通 RAG 中完成正文导入的结构化来源。`validate` 仅校验，不写 Neo4j；`sync` 在 `dryRun=true` 时同样仅预览。调用方必须拥有当前 KB 访问权，且请求体 `kbId` 必须严格等于路径 `kbId`。浏览器和外部调用方不应调用 Python internal 地址。

**请求体 `manifest` 字段白名单**

| 路径 | 类型 | 限制/说明 |
|---|---|---|
| `schemaVersion` / `version` | string | 1–32 / 1–128 字符。|
| `kbId` | string | 1–64 字符，必须等于路径 KB ID。|
| `sourceNamespace` / `sourceRef` | string | 1–64 / 1–512 字符；两者与 `kbId` 定义同步隔离范围。|
| `entities` | array | 最多 1000 项；每项仅允许 `externalId`（1–128）、`externalType`（1–64）、`name`（1–512）、可选 `status`（≤64）、`version`（≤128）、`sourceRef`（≤512）、`contentHash`（≤256）、`description`（≤4000）。|
| `relations` | array | 最多 5000 项；每项仅允许 `fromExternalId`、`toExternalId`（各 1–128）、`relation`（1–64），可选 `impactDirection`（`follow`/`reverse`/`both`，默认 `both`）、`sourceRef`、`evidenceRef`（各 ≤512）、`evidence`（≤4000）、`version`（≤128）。端点必须属于同一 manifest。|
| `dryRun` | boolean | sync 的查询参数，默认 `false`；`true` 不写入图。|

响应 `data` 白名单为 `accepted`、`dry_run`、`kb_id`、`source_namespace`、`source_ref`、`version`、`entity_count`、`relation_count`、`relation_counts`、`anchor_candidates`、`written_entities`、`written_relations`、`anchored_entities`、`unanchored_entities`、`deleted_relations`、`deleted_entities`、`errors`。`relation_counts` 的 key 仅是 manifest 内关系语义、value 为数量；`errors` 只含受控错误摘要。

`GET /relationship-sources` 仅返回已登记来源和同步请求历史，不返回 manifest 正文或原始 JSON。查询参数仅允许 `sourceNamespace`（可选，最长 64）、`pageNo`（默认 1）和 `pageSize`（默认 20，最大 100）。响应 `data.sources[]` 白名单为 `id`、`kb_id`、`source_namespace`、`source_ref`、`version`、`status`（`success` / `failed`）、`last_synced_at`、`updated_at`；`data.history` 为 `{pageNo,pageSize,total,list}`，其中 `list[]` 白名单为 `id`、`source_id`、`source_namespace`、`source_ref`、`version`、`operation_status`（`success` / `failed`）、`entity_count`、`relation_count`、`anchored_entities`、`unanchored_entities`、`deleted_relations`、`deleted_entities`、`error_summary`、`created_at`。

`POST /relationship-sources/{sourceId}/rerun` 只接受 `dryRun` 查询参数，`sourceId` 必须属于路径 KB。服务端仅使用已登记并经字段白名单净化的 manifest 快照重放；请求体不得提供 manifest、令牌、凭据、Cypher 或正文。`dryRun=true` 不写图也不新增来源/历史记录，其他重放会写入一条同步历史。以上记录描述同步请求的完成结果，**不是** `kb_task` 异步任务，不出现在既有任务中心。

同步仅替换 `(kbId, sourceNamespace, sourceRef)` 范围的声明图，不删除自动抽取图、其他来源、Chunk、Document 或检索索引；任何错误、Neo4j 不可用或功能开关关闭都不会影响正文上传和普通检索。接口不接受 Cypher、Neo4j 内部 ID、数据库凭据或任意遍历表达式，响应不会返回这些值或完整正文。

---

> **内部接口**（不在本文档范围）：`upstream/kbs/{kbId}/structured-sources/publish`（仅已登记跨系统调用方）、`config`、`members`、`tasks`、`feedback`、`system/models`、`system/presets`、`data-sources`（包括 `sync`、`sync-runs`、`sync-tasks`）、`auth`、`raw-content`、`versions`、`rollback`、`preview-chunks`、`replace-file`（文件替换）、`chunks-subresource`（分块编辑/删除）等管理 UI 专用端点。

### 2.2 通用请求头

所有接口必须携带以下 Header（除健康检查外）：

| Header | 必填 | 说明 |
|---|---|---|
| `Content-Type` | 是 | `application/json`（文件上传使用 `multipart/form-data`） |
| `X-Trace-Id` | 建议 | 全链路追踪 ID，外部调用方应主动传入以便端到端串联；浏览器发起的请求未传时服务端自动生成 UUID。Java 侧自动注入到 `TraceIdHolder` 和 SLF4J MDC，Python 侧自动注入到日志 `extra.trace_id` |
| `Authorization` | 视场景 | 场景一见 §2.3，场景二必填 |

调用示例：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/kbs \
  -H "Content-Type: application/json" \
  -H "X-Trace-Id: aiops-1718694000-a1b2c3d4" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"kbCode":"example_kb","kbName":"示例知识库","kbType":"team"}'
```

### 2.3 鉴权与权限

RAG 平台采用 **Sa-Token 会话认证** + **跨系统 Bearer 凭证** 双层认证机制。跨系统调用只接受两类标准凭证，旧三段式简单 Token 已彻底移除。

**场景一：同一套用户体系**

调用方与 RAG 平台共用同一套用户库，用户已在 RAG 平台登录并持有 Sa-Token 会话 Cookie。HTTP 请求直接携带该 Cookie，平台自动从会话中识别当前用户身份，**无需额外的 Authorization Header**。

**场景二：不同用户体系**

调用方有自己的用户体系，需在 HTTP Header 中传递跨系统 Bearer 凭证，二选一：

1. **团队级 API Key（推荐）**：在平台「应用 / API Key」管理页创建 `sk-rag-` 前缀 Key，绑定用户、团队、能力范围与知识库白名单，明文只在创建时回传一次。

   ```
   Authorization: Bearer sk-rag-xxxxxxxx
   ```

2. **HS256 JWT 服务 Token**：由调用方持密钥签发，或用 clientId/clientSecret 调用 `POST /rag/auth/service-token/exchange` 换取短效服务 Token；JWT 须含 `systemId`、`externalUserId`、`internalUserId` 声明，`systemId` 必须命中平台白名单，服务端验签并校验时效。

   ```
   Authorization: Bearer <HS256 JWT>
   ```

| JWT 声明 | 说明 |
|---|---|
| `systemId` | 调用方系统标识，须在平台白名单 |
| `externalUserId` | 调用方系统中的用户 ID（subject，问答隔离以此为准） |
| `internalUserId` | RAG 平台内部用户 ID，权限过滤基于此 ID |

> `CrossSystemAuthInterceptor` 解析凭证后创建 `UnifiedIdentity` 注入请求上下文。API Key 的能力范围与知识库白名单实时读取 `kb_api_key` 表；JWT 链路保持验签 + 白名单校验。

RAG 平台基于凭证绑定的身份进行权限过滤，调用方只能检索到该身份有权访问的数据。若检索命中数为 0，可能是当前身份无权访问。

> **历史说明**：旧三段式简单 Token（`systemId:externalUserId:internalUserId`，如 `aiops:zhangsan:2`）及其 `legacySimpleTokenEnabled` 开关已彻底移除，平台不再接受该格式。

### 2.4 通用响应格式

```json
{
  "code": "200",
  "message": "success",
  "traceId": "46db6136-cd46-42d6-9649-5895fa073fc8",
  "data": { ... }
}
```

| 字段 | 说明 |
|---|---|
| `code` | 业务状态码，`"200"` 表示成功 |
| `message` | 状态描述 |
| `traceId` | 请求追踪 ID，排查问题时提供给平台 |
| `data` | 业务数据，各接口结构不同 |

### 2.5 分页格式

列表类接口（`GET /kbs`、`GET /items`）使用统一分页参数：

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `pageNo` | Integer | 否 | 1 | 页码 |
| `pageSize` | Integer | 否 | 20 | 每页条数，最大 200 |

响应 `data` 封装为 `PageVO`：`{ "list": [...], "total": 125, "pageNo": 1, "pageSize": 20 }`。

### 2.6 通用错误码

| code | 含义 |
|---|---|
| `"200"` | 成功，请求正常处理 |
| `"400"` | 请求参数错误，如缺参、格式错误、范围不合法 |
| `"401"` | 未认证/认证失效，需重新登录或检查 Token |
| `"403"` | 无权访问，当前用户无目标资源访问权限 |
| `"404"` | 资源不存在，如 kbId/itemId 对应记录不存在 |
| `"409"` | 资源冲突，如 kbCode 重复 |
| `"500"` | 服务端内部错误，如 Python 侧处理失败 |
| `"502"` | 外部依赖异常，如 LLM 调用失败、向量检索服务不可用 |
| `"503"` | 服务暂不可用，如检索底座/任务系统不可用 |

### 2.7 知识组织方式：两级文件夹 + 标签模式

RAG 平台提供**两级文件夹体系**和**标签分类**三种组织方式。两级文件夹解决"在哪里找"（按部门/系统归档知识库 + 按模块/类别归档文档），标签解决"按什么维度筛"（多维度灵活过滤）。调用方可根据业务场景选择或组合使用。

---

**方式一：平台级文件夹（KB Folder）—— 组织知识库**

在"知识库管理"页面可以创建多级文件夹目录，将知识库按业务系统/部门/项目分组归档：

```
平台根目录
├── 📁 文件夹「系统A团队」
│   ├── 📚 知识库「系统A-接口文档」
│   ├── 📚 知识库「系统A-故障案例」
│   └── 📁 文件夹「系统A-子项目」
│       └── 📚 知识库「子项目-设计文档」
└── 📁 文件夹「系统B团队」
    ├── 📚 知识库「系统B-部署手册」
    └── 📚 知识库「系统B-运维手册」
```

- 文件夹和知识库共用 `kb_knowledge_base` 表，通过 `kb_type='folder'` 区分文件夹与普通知识库
- 通过 `parentId` 实现多级嵌套（`parentId=0` 或为空表示在平台根目录）
- 创建文件夹：`POST /ai-rag-service-java/rag/kbs/folders`（详见 §3.16）
- 查看层级路径（面包屑）：`GET /ai-rag-service-java/rag/kbs/{kbId}/paths`（详见 §3.17）
- 查询某文件夹下的子知识库/子文件夹：`GET /ai-rag-service-java/rag/kbs?parentId={folderId}`

**方式二：知识库内文件夹（Item Folder）—— 组织文档**

在每个知识库内部，可以创建多级文件夹目录来组织文档：

```
知识库「系统A-接口文档」
├── 📁 文件夹「HTTP接口」
│   ├── 📄 文档「用户管理接口.md」
│   └── 📄 文档「订单管理接口.md」
├── 📁 文件夹「RPC接口」
│   └── 📄 文档「gRPC接口规范.md」
└── 📄 文档「接口设计总览.md」
```

- 文件夹和文档共用 `kb_item` 表，通过 `knowledge_type='folder'` 区分文件夹与普通文档
- 通过 `parentId` 实现多级嵌套（`parentId=0` 或为空表示在知识库根目录）
- 创建文件夹：`POST /ai-rag-service-java/rag/items/folders`（详见 §3.11）
- 查看层级路径（面包屑）：`GET /ai-rag-service-java/rag/items/{itemId}/paths`（详见 §3.12）
- 查询某文件夹下的子对象：`GET /ai-rag-service-java/rag/items?parentId={folderId}`

**方式三：标签/KV 模式（Tag Mode）**

通过标签实现扁平的 key-value 多维度分类，一个知识对象可同时携带多个标签：

- 标签体系通过 `kb_tag` 表统一管理，标签本身支持树状层级（`parent_tag_id`）
- 创建知识对象时通过 `tags` 参数打标：`"tags": ["系统A", "故障排查", "P0"]`
- **检索时通过 `filters.tags` 实现等效的"按分类过滤"**：

```json
{
  "query": "升级失败",
  "knowledgeBaseIds": ["<kbId>"],
  "filters": { "tags": ["系统A"] },
  "limit": 10
}
```

**两级文件夹对比**：

| 维度 | 平台级文件夹（KB Folder） | 知识库内文件夹（Item Folder） |
|---|---|---|
| 作用范围 | 整个平台（跨知识库） | 单个知识库内部 |
| 组织对象 | 知识库 | 文档/知识对象 |
| 存储表 | `kb_knowledge_base` | `kb_item` |
| 类型区分 | `kb_type='folder'` | `knowledge_type='folder'` |
| 创建接口 | `POST /ai-rag-service-java/rag/kbs/folders` | `POST /ai-rag-service-java/rag/items/folders` |
| 路径查询 | `GET /ai-rag-service-java/rag/kbs/{kbId}/paths` | `GET /ai-rag-service-java/rag/items/{itemId}/paths` |
| 子对象列表 | `GET /ai-rag-service-java/rag/kbs?parentId=...` | `GET /ai-rag-service-java/rag/items?parentId=...` |

**三种方式的综合对比**：

| 维度 | 平台级文件夹 | 知识库内文件夹 | 标签模式 |
|---|---|---|---|
| 结构 | 树状层级 | 树状层级 | 扁平 KV |
| 唯一归属 | ✅（一个 KB 在一个文件夹下） | ✅（一个文档在一个文件夹下） | ❌（一个文档可有多个标签） |
| 路径感知 | 支持面包屑 | 支持面包屑 | 无层级路径 |
| 检索过滤 | `GET /ai-rag-service-java/rag/kbs?parentId=...` | `GET /ai-rag-service-java/rag/items?parentId=...` | `filters: {"tags": [...]}` |
| 适用场景 | 按部门/系统/项目归档知识库 | 按模块/类别归档文档 | 多维度灵活分类 |

> **推荐实践**：
> - **平台级文件夹**用于知识库的顶层组织（如按团队、系统归档），一次性规划好目录结构
> - **知识库内文件夹**用于单个知识库内部的文档分类，适合文件归档式管理
> - **标签模式**适合外部调用方（如 AI-Ops）—— 用 `tags: ["sys-a", "fault-case"]` 标记"系统A的故障案例"，检索时通过 `filters.tags` 精准过滤，无需手动维护文件夹树
> - 三种方式互不冲突，可同时使用。例如：平台级文件夹按团队组织 → 知识库内按模块建文件夹 → 文档额外打上多维度标签

---

## 3. 接口详情

### 3.1 语义检索

```
POST /ai-rag-service-java/rag/search
```

在 RAG 知识库中执行语义检索，返回最相关的知识分块列表。

**请求体**：

```json
{
  "query": "交换机升级失败怎么排查",
  "knowledgeBaseIds": ["<kbId>"],
  "itemIds": ["<itemId>"],
  "knowledgeBaseCodes": ["sys_a_kb"],
  "limit": 10,
  "searchMode": "hybrid",
  "needRerank": true,
  "vectorTopK": 20,
  "bm25TopK": 20,
  "titleTopK": 20,
  "vectorWeight": 0.50,
  "bm25Weight": 0.35,
  "titleWeight": 0.15,
  "entityTopK": 20,
  "entityWeight": 0.05,
  "tagTopK": 20,
  "tagWeight": 0.05,
  "rerankTopN": 10,
  "scoreThreshold": 0.3,
  "searchIntent": "precise",
  "contextWindow": 2,
  "relationshipExpansion": {
    "enabled": true,
    "sourceNamespace": "points-prd",
    "anchorEntityIds": ["story-3"],
    "maxHops": 1,
    "neighborLimit": 20,
    "chunkLimit": 20,
    "allowedRelations": ["dependsOn"]
  },
  "filters": {"knowledgeTypes": ["document"], "tags": ["升级"], "extAttrs": {"severity": "high"}},
  "exclude": {"extAttrs": {"root_cause": "network"}},
  "sortBy": [{"field": "score", "order": "desc"}],
  "returnFields": ["itemId", "title", "snippet", "score"],
  "resultView": "structured"
}
```

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `query` | String | **是** | - | 检索查询文本，长度 1-200 |
| `knowledgeBaseIds` | String[] | 否 | 全部 | 限定知识库 ID 列表。**必须传 19 位 Snowflake ID 的字符串形式**，避免大数精度丢失。与 `knowledgeBaseCodes` 同时传时**后者优先** |
| `itemIds` | String[] | 否 | - | 限定参与召回的知识对象（文档）ID 列表，最多 100 项；仅能缩小 `knowledgeBaseIds` 的范围。每项必须是未删除、非 folder 且属于已请求知识库的文档，否则返回 `400`。未传或空数组时检索整个知识库。限定文档时关系增强和多跳子图候选不会参与，避免混入未选文档。 |
| `knowledgeBaseCodes` | String[] | 否 | - | **v1.2 新增** 知识库编码列表，优先于 `knowledgeBaseIds`。调用方无需关心 Snowflake ID，只需维护 `{系统A→sys_a_kb}` 的字符串映射 |
| `limit` | Integer | 否 | 10 | 返回条数上限，范围 1-100 |
| `searchMode` | String | 否 | `hybrid` | 召回模式：`vector`（纯向量）/ `keyword`（纯 BM25 关键词）/ `title_tag`（标题匹配）/ `hybrid`（多路融合召回+ReRank，**推荐**） |
| `needRerank` | Boolean | 否 | `true` | 是否启用 ReRank 语义重排序 |
| `enableHyde` | Boolean | 否 | 跟随全局开关（默认 `false`） | 是否启用 HyDE 假设文档嵌入；`true` 时用 LLM 生成的假设文档做向量召回，BM25 仍用原 query。未配置有效 LLM 或生成失败时自动回退原 query，不影响检索结果 |
| `vectorTopK` | Integer | 否 | 知识库配置 | 向量召回候选数，决定从向量索引中取 top 几条进入融合，不超过 `limit` |
| `bm25TopK` | Integer | 否 | 知识库配置 | BM25 关键词召回候选数，同上 |
| `titleTopK` | Integer | 否 | 知识库配置 | 标题匹配召回候选数，同上 |
| `entityTopK` | Integer | 否 | 知识库配置 | GraphRAG 实体锚定召回候选数，同上（需 NEO4J_ENABLED=true 且 ENABLE_GRAPH_RAG=true） |
| `vectorWeight` | Double | 否 | 知识库配置 | 向量召回的融合权重 [0, 1]，五路权重之和为 1 |
| `bm25Weight` | Double | 否 | 知识库配置 | BM25 召回的融合权重 [0, 1] |
| `titleWeight` | Double | 否 | 知识库配置 | 标题召回的融合权重 [0, 1] |
| `entityWeight` | Double | 否 | 知识库配置 | GraphRAG 实体锚定召回的融合权重 [0, 1] |
| `tagWeight` | Double | 否 | 知识库配置 | **v1.8 新增：** 标签检索的融合权重 [0, 1]，独立标签召回通道（§3.9.6）的权重占比 |
| `tagTopK` | Integer | 否 | 知识库配置 | **v1.8 新增：** 标签检索召回候选数，决定从标签索引中取 top 几条进入融合 |
| `rerankTopN` | Integer | 否 | 知识库配置 | ReRank 排序后保留条数（覆盖知识库配置） |
| `scoreThreshold` | Double | 否 | 0 | 检索得分最低阈值 [0, 1]，低于此分数的结果会被过滤 |
| `filters` | Map | 否 | - | **P1 新增：** 过滤条件。支持的字段详见下表"filters 支持字段" |
| `exclude` | Map | 否 | - | **v1.3 新增：** 排除/否定过滤条件。排除匹配条件的文档，与 `filters` 为 AND 逻辑，`exclude` 内部多个条件为 AND 逻辑。支持的 key 同 `filters` |
| `sortBy` | Array | 否 | `score desc` | **P1 新增：** 排序策略。格式 `[{"field": "score", "order": "desc"}]`。支持的排序字段详见下表"sortBy 支持字段" |
| `returnFields` | Array | 否 | 全部 | **P1 新增：** 返回字段裁剪，如 `["itemId", "title", "snippet", "score", "typedAttributes.severity"]`。不传则返回全部字段。完整字段列表见 [附录 C](#附录c-扩展字段速查索引) |
| `resultView` | String | 否 | `snippet` | **P1 新增：** 结果视图。`snippet`（文本片段，含高亮，不含 typedAttributes/metadata）/ `structured`（含 typedAttributes/metadata 结构化字段） |
| `minFreshness` | Double | 否 | - | **v1.6 新增：** 最小新鲜度阈值 [0, 1]，过滤掉 freshness 低于此值的知识。用于过滤已严重过时（STALE）的知识 |
| `freshnessPreset` | String | 否 | - | **v1.6 新增：** 新鲜度预设模式（推荐）。AI 根据用户意图自动选择，无需理解衰减数学。`realtime`（7天半衰期，0.5过滤）/ `recent`（90天半衰期，0.3过滤）/ `standard`（365天半衰期，不过滤，默认）/ `longterm`（730天线性衰减，不过滤）/ `permanent`（不衰减，不过滤）。与 `minFreshness` 同时传时，`minFreshness` 覆盖预设中的过滤阈值 |
| `searchIntent` | String | 否 | `balanced` | **v1.7 新增：** 搜索意图预设。`precise`（精确检索，侧重语义相关性）/ `overview`（全景概览，放宽召回 topK）/ `troubleshoot`（故障排查，BM25 权重优先）/ `quick_fact`（快速事实，低延迟短答案）/ `balanced`（均衡模式，默认） |
| `contextWindow` | Integer | 否 | 0 | **v1.7.1 新增：** 上下文窗口大小，返回命中 chunk 的上下文以提供更完整上下文。命中块带小节标题(sectionTitle)时按「同小节」展开返回该节全部分块；无标题时回退为命中块前后各 N 个相邻 chunk。范围 0-20，默认 0（仅命中 chunk）。扩展信息记录在响应 `metadata.contextWindow`（`expansionMode`/`sectionTitle`/`returnedChunks` 等）中 |
| `relationshipExpansion` | Object | 否 | disabled | **v2.6 新增：** 声明式关系增强检索；仅 `enabled=true` 生效，缺失或 `false` 时完全维持既有搜索链路。子字段白名单见下表。 |

#### `relationshipExpansion` 子字段（v2.6）

| 子字段 | 类型 | 必填 | 约束/白名单 | 说明 |
|---|---|---:|---|---|
| `enabled` | Boolean | 否 | `true` / `false`；默认 `false` | 必须显式为 `true` 才执行；缺失/`false` 不调用图服务。|
| `sourceNamespace` | String | enabled=true 时是 | 1–64 字符 | 预注册的来源命名空间，例如 `points-prd`。|
| `anchorEntityIds` | Array<String> | enabled=true 时是 | 1–20 项；每项 1–128 字符 | 外部实体 ID；禁止 Neo4j 内部 ID、Cypher 和凭据。|
| `maxHops` | Integer | 否 | `1` / `2`；默认 `1` | 有界关系路径跳数。|
| `neighborLimit` | Integer | 否 | 1–200；默认 50 | 路径/邻居候选上限，服务端可收紧。|
| `chunkLimit` | Integer | 否 | 1–200；默认 50 | 每条关系路径回取正文 chunk 的上限，服务端可收紧。|
| `allowedRelations` | Array<String> | 否 | 0–100 项；每项 1–64 字符 | 仅允许匹配这些来源已声明的关系语义；空数组不额外过滤。|

> `knowledgeBaseCodes` 会先被解析，敏感知识库过滤完成后才可进入关系扩展。图功能未启用、调用超时或失败、锚点不存在、候选为空时，接口仍返回普通 RAG 基线结果；关系解释只在 `resultView=structured` 的 `metadata` 中返回。

#### filters 支持字段

以下字段均可作为 `filters` 的一级 key 传入：

| key | 类型 | 说明 | 示例 |
|---|---|---|---|
| `knowledgeTypes` | String[] | 知识类型过滤 | `["document", "faq"]` |
| `kbIds` | String[] | 知识库 ID 过滤 | `["101", "102"]` |
| `teamIds` | String[] | 团队 ID 过滤 | `["team-1"]` |
| `tags` | String[] | 标签过滤（AND 逻辑） | `["升级", "故障排查"]` |
| `status` | String | 状态过滤 | `"active"` |
| `visibility` | String | 可见性过滤 | `"team"` |
| `parentId` | Long | **v1.4 新增** 父文件夹 ID 过滤，限定检索范围到某个文件夹下（仅包含直接子项，不含子文件夹下的内容）。传入 0 或空表示不限制 | `0` |
| `createdAtRange` | Object | 创建时间范围 | `{"from": "2026-01-01", "to": "2026-12-31"}` |
| `updatedAtRange` | Object | 更新时间范围 | `{"from": "2026-07-01", "to": "2026-07-15"}` |
| `extAttrs` | Object | **扩展属性过滤**（调用方自管理字段，无平台侧白名单） | `{"severity": "high", "fault_case": "network", "systemCode": "crm", "docClass": "requirement_doc"}` |

> **操作符白名单（P2.1 严格拒绝）**：`eq`（等值）、`in`（列表匹配）、`range`（仅 `createdAtRange`/`updatedAtRange`）、`contains`（仅 `tags` 数组字段）。未知字段或未知操作符返回 `400`，不再静默忽略。
>
> **extAttrs 子字段**：开放使用，无需注册。每个调用方管理自己的 extAttrs 命名空间。若过滤字段在实际数据中不存在，Qdrant/ES 自然为空命中。安全边界由 `kbIds/teamIds/visibilityScope` 保证。
>
> **平台一期推荐标准键**：为支持“逻辑多类、物理少库”的通用治理模式，推荐优先使用 `systemCode`、`docClass`、`traceId`、`version`、`versionStatus`、`function`、`page` 等字段；这些键支持写入、`filters.extAttrs` 过滤和 `typedAttributes` 返回。

#### sortBy 支持字段

| field | 说明 |
|---|---|
| `score` | 相关性得分（融合后） |
| `rerankScore` | ReRank 重排序得分 |
| `updatedAt` | 更新时间 |
| `createdAt` | 创建时间 |
| `verified` | 验证标记 |
| `referenceCount` | 引用计数 |

每项格式：`{"field": "score", "order": "desc"}`（`order` 取值 `asc` 或 `desc`）

> **参数优先级**：`vectorTopK` 等检索参数传入时**覆盖知识库配置**，不传则使用知识库配置的默认值。<br>
> **权重约束**：五路权重之和建议为 1。若某路召回不需要，可设其 topK 为 0。<br>
> **老客户端兼容**：`filters`/`sortBy`/`returnFields`/`resultView` 为 P1 新增字段，老客户端不传不影响使用。

**响应 `data`**：

```json
{
  "query": "交换机升级失败怎么排查",
  "total": 2,
  "hits": [
    {
      "itemId": "<itemId>",
      "kbId": "<kbId>",
      "title": "设备升级失败排查手册",
      "itemTitle": "设备升级失败排查手册",
      "snippet": "当升级失败时，先检查镜像版本与设备型号是否匹配...",
      "score": 0.92,
      "rerankScore": 0.95,
      "chunkType": "text",
      "sectionTitle": "升级异常处理",
      "sourceType": "upload",
      "sourceUrl": null,
      "sourceRef": null,
      "sourcePage": 8,
      "chunkNo": 3,
      "knowledgeType": "document",
      "totalChunksInDoc": 15,
      "snippetLength": 48,
      "highlights": ["升级失败", "镜像版本"],
      "typedAttributes": {"severity": "high", "fault_case": "network", "module_name": "contract-service"},
      "metadata": {"recall_sources": ["vector", "keyword"], "versionNo": 1, "matchReasons": {"vector": {"weight": 0.5, "weightedScore": 0.46}, "keyword": {"weight": 0.35, "weightedScore": 0.28}, "title_tag": {"weight": 0.15, "weightedScore": 0.12}, "hitCount": 2, "multiHitBonus": 0.05}, "contextWindow": {"contextWindow": 3, "expansionMode": "section", "sectionTitle": "安装与升级", "returnedChunks": 5, "matchedChunkNo": 4}, "source": "relationship", "anchor": "story-3", "relation": ["dependsOn"], "hop": 1, "path": ["story-3", "story-2"]},
      "freshness": 0.85,
      "staleness": "FRESH",
      "stalenessWarning": "该知识已创建 30 天，可信度 85%，状态良好",
      "staleThreshold": 0.2,
      "decayModel": "EXP",
      "decayHalfLifeDays": 180,
      "initialConfidence": 0.9,
      "createdAt": "2026-06-25T10:00:00",
      "ageDays": 30,
      "imageUrl": null
    }
  ]
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `query` | String | 实际使用的查询文本 |
| `total` | Integer | 命中条数 |
| `hits[].itemId` | String | 知识对象 ID（Snowflake 19 位字符串） |
| `hits[].kbId` | String | 所属知识库 ID（Snowflake 19 位字符串） |
| `hits[].title` | String | 知识对象标题 |
| `hits[].itemTitle` | String | 知识对象标题（同 title） |
| `hits[].snippet` | String | 匹配的分块文本片段 |
| `hits[].score` | Double | 相关性得分，范围 0-1 |
| `hits[].rerankScore` | Double | ReRank 重排序得分（`needRerank=true` 时返回） |
| `hits[].chunkType` | String | 分块类型：`text` / `table` / `faq` / `title` / `image` / `code` / `semantic` / `policy_clause` |
| `hits[].sectionTitle` | String | 所属章节标题（有章节结构的文档） |
| `hits[].sourceType` | String | 来源：`upload` / `manual_input` / `feishu` / `confluence` / `url_import` / `api_push` 及扩展连接器类型 |
| `hits[].sourceUrl` | String | 原始文件 URL（如有） |
| `hits[].sourceRef` | String | 来源引用标识 |
| `hits[].sourcePage` | Integer | 源文件页码（PDF/Word） |
| `hits[].chunkNo` | Integer | 分块在文档中的序号（1-based） |
| `hits[].knowledgeType` | String | 知识类型：`document` / `faq` / `folder` / `image`；API 推送另接受 `incident` / `case` / `ticket` |
| `hits[].totalChunksInDoc` | Integer | 该文档总分块数 |
| `hits[].snippetLength` | Integer | 片段文本长度 |
| `hits[].highlights` | Array | 命中关键词高亮列表 |
| `hits[].typedAttributes` | Map | **P1 新增：** 类型化扩展属性。仅在 `resultView=structured` 时返回。来源：`kb_item.ext_attrs`。按调用方声明的 `returnFields` 返回对应字段，未声明则不返回。可通过 `returnFields` 裁剪（如 `["typedAttributes.severity"]`） |
| `hits[].metadata` | Map | **P1 新增：** 检索元数据。仅在 `resultView=structured` 时返回。包含 `recall_sources`（召回来源，如 `["vector","keyword"]`）、`versionNo`（索引版本号）、`matchReasons`（**v1.7 新增** 各召回源加权得分详情与 hitCount/multiHitBonus，Map 结构）、`contextWindow`（**v1.7.1 新增** 当请求 `contextWindow>0` 时记录上下文扩展信息：`expansionMode`(`section`/`chunkNo`)、`sectionTitle`、`returnedChunks`、`matchedChunkNo`）等调试追踪信息 |
| `hits[].freshness` | Double | **v1.6 新增：** 知识新鲜度得分 [0, 1]，值越高表示知识越新鲜。已参与最终 `score` 的加权计算（`finalScore = score × freshness`） |
| `hits[].staleness` | String | **v1.6 新增：** 知识过时状态标记：`FRESH`（新鲜，freshness > 0.6）/ `AGING`（正在老化，0.2–0.6）/ `STALE`（已过时，< 0.2） |
| `hits[].stalenessWarning` | String | **v1.6 新增：** 人类可读的过期提示，如"该知识已创建 540 天，可信度已衰减至 23%，建议更新" |
| `hits[].staleThreshold` | Double | **v1.6 新增：** 过时判定阈值 [0, 1]，freshness 低于此值视为 `STALE`。默认 `0.2`，可从 `ext_attrs` 的 `staleThreshold` 自定义 |
| `hits[].decayModel` | String | **v1.6 新增：** 该条知识写入时设置的衰减函数类型：`EXP` / `GAUSS` / `LOGISTIC` / `LINEAR` / `NONE` |
| `hits[].decayHalfLifeDays` | Integer | **v1.6 新增：** 半衰期（天），知识可信度衰减到 50% 所需天数 |
| `hits[].initialConfidence` | Double | **v1.6 新增：** 写入时调用方设定的初始可信度 [0, 1] |
| `hits[].createdAt` | String | **v1.6 新增：** 知识对象创建时间（ISO 8601 格式） |
| `hits[].ageDays` | Long | **v1.6 新增：** 知识已存在的天数（从创建时间到当前检索时刻） |
| `hits[].imageUrl` | String | **v1.8 新增：** 图片分片（chunkType=image）的预签名 URL，用于多模态检索结果的前端图片预览 |

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/search \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "query": "交换机升级失败怎么排查",
    "knowledgeBaseIds": ["<kbId>"],
    "limit": 5,
    "searchMode": "hybrid"
  }'
```

**Java 示例（Hutool，JDK 8 兼容）**：

```java
import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

public class RagHttpClient {
    private final String baseUrl;
    private final String token;

    public RagHttpClient(String baseUrl, String token) {
        this.baseUrl = baseUrl;
        this.token = token;
    }

    public JSONObject search(String query, String[] kbIds, int limit) {
        JSONObject body = JSONUtil.createObj()
                .set("query", query)
                .set("knowledgeBaseIds", kbIds)
                .set("limit", limit);

        String resp = HttpRequest.post(baseUrl + "/ai-rag-service-java/rag/search")
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .body(body.toString())
                .execute()
                .body();

        return JSONUtil.parseObj(resp).getJSONObject("data");
    }
}

// 使用
RagHttpClient client = new RagHttpClient(
        "https://your-rag-platform.com/ai-rag-service-java",
        "sk-rag-xxxxxxxx"  // 团队级 API Key；也可替换为 HS256 JWT
);
JSONObject result = client.search("交换机升级失败", new String[]{"<kbId>"}, 5);
System.out.println(result.toJSONString(2));
```

---

### 3.2 问答

```
POST /ai-rag-service-java/rag/ask
```

基于 RAG 知识库回答用户问题。内部先执行语义检索获取相关上下文，再调用 LLM 生成答案，可返回引用来源。

> **与搜索的区别**：`/rag/search` 只做检索召回，返回相关分块列表；`/rag/ask` 在检索基础上调用大模型生成自然语言回答。

**请求体**：

```json
{
  "query": "客服收到升级失败问题应该怎么回答",
  "kbIds": ["<kbId>"],
  "topK": 8,
  "contextLimit": 6,
  "needSearchOnly": false,
  "needReferences": true,
  "searchOverrides": {
    "searchMode": "hybrid",
    "needRerank": true,
    "vectorWeight": 0.5,
    "bm25Weight": 0.3,
    "titleWeight": 0.2
  }
}
```

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `query` | String | 否* | - | 用户问题，最长 500。*图文问答下可为空，但要求 `query` 与 `images` 至少一个非空 |
| `kbIds` | String[] | 否 | 全部可见 | 限定知识库 ID 列表（Snowflake 19 位字符串） |
| `topK` | Integer | 否 | 8 | 检索召回条数，即送入 LLM 的上下文条数 |
| `contextLimit` | Integer | 否 | 6 | 送入 LLM 的上下文条数上限，取 `min(topK, contextLimit)` |
| `needSearchOnly` | Boolean | 否 | `false` | 设为 `true` 时**仅返回检索结果，不调用 LLM 生成答案** |
| `needReferences` | Boolean | 否 | `true` | 是否返回引用来源列表 |
| `searchOverrides` | Object | 否 | - | **v1.9 新增** 检索参数覆写（可选）。仅非 null 字段生效，null 字段保持服务端默认行为。子字段见下表 |
| `images` | Object[] | 否 | - | **v1.10 新增** 图文问答图片列表（多图），每项 `{ "base64": "data:image/png;base64,...", "mime": "image/png" }`。`mime` 可空（从 data URI 解析或默认 `image/png`）。单张 ≤20MB、单轮 ≤9 张（`rag.ask.multimodal-max-images`）。优先于单图字段 |
| `imageBase64` / `imageMime` | String | 否 | - | 单图输入（向后兼容）；`images` 非空时忽略 |
| `imageMode` | String | 否 | `ocr_rag` | 图文问答模式：`ocr_rag`=OCR 文字并入检索与生成（默认）；`image_only`=只看图不查库，答案标注"未检索知识库" |
| `ocrEnabled` | Boolean | 否 | `true` | 是否执行查询侧 OCR（`image_only` 模式忽略） |
| `conversationId` | String | 否 | - | 多轮会话 ID（需服务端开启 `rag.ask.conversation`）；**图片不落历史**，后续轮次需重新带图 |

> **图文问答开关**：图片能力需在服务端开启 `rag.ask.multimodal-enabled=true` 且当前 LLM 支持 vision；OCR 需在系统"模型管理"配置 multimodal 视觉模型（`modelDomainService.listByType("multimodal")`，取默认或首个）。未开启时图片/OCR 被忽略，走纯文本链路。

**`searchOverrides` 子字段**：

| 子字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `searchMode` | String | - | 召回模式：`vector` / `keyword` / `title_tag` / `hybrid` |
| `needRerank` | Boolean | - | 是否启用 rerank 重排序 |
| `vectorTopK` | Integer | - | 向量召回 TopK |
| `bm25TopK` | Integer | - | BM25 召回 TopK |
| `titleTopK` | Integer | - | 标题召回 TopK |
| `vectorWeight` | Double | - | 向量融合权重 [0,1] |
| `bm25Weight` | Double | - | BM25 融合权重 [0,1] |
| `titleWeight` | Double | - | 标题融合权重 [0,1] |
| `entityWeight` | Double | - | 实体锚定融合权重 [0,1] |
| `entityTopK` | Integer | - | 实体锚定召回 TopK |
| `tagWeight` | Double | - | 标签检索融合权重 [0,1] |
| `tagTopK` | Integer | - | 标签检索召回 TopK |
| `rerankTopN` | Integer | - | rerank 后保留数量 |
| `scoreThreshold` | Double | - | 检索得分阈值 [0,1] |
| `searchIntent` | String | - | 检索意图预设：`precise` / `overview` / `troubleshoot` / `quick_fact` / `balanced` |
| `freshnessPreset` | String | - | 新鲜度预设：`realtime` / `recent` / `standard` / `longterm` / `permanent` |
| `contextWindow` | Integer | - | **v1.7.1：** 分块上下文窗口大小（0-20）；命中块带小节标题时按同节展开，否则返回相邻 chunk |
| `relationshipExpansion` | Object | 关闭 | **v2.6：** 声明式关系扩展（高级，默认关闭）。开启需 `enabled=true` + `sourceNamespace` + `anchorEntityIds`；需 `CAP_RETRIEVE`/问答对应鉴权。参数校验/范围见 §检索接口 `relationshipExpansion` 子字段；会增加一次图扩展查询开销（失败降级保留基线结果），仅做关系候选补充与去重，不等同于 `ragGraphQuery` 图谱分析工具 |
| `filters` | Map | - | 过滤条件（白名单字段 + extAttrs 扩展映射） |
| `exclude` | Map | - | 排除/否定过滤条件 |
| `sortBy` | Array | - | 排序策略，每项含 `{ "field": "string", "order": "asc" \| "desc" }` |

**响应 `data`**：

```json
{
  "answer": "建议先确认设备型号和镜像版本是否匹配。若版本不匹配，引导客户下载正确版本并按步骤升级...",
  "references": [
    {
      "itemId": "<kbId>",
      "title": "设备升级失败排查手册",
      "snippet": "当升级失败时，先检查镜像版本与设备型号是否匹配...",
      "score": 0.92
    }
  ],
  "searchResults": []
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `answer` | String | LLM 生成的回答 |
| `references` | Array | 引用的知识来源列表，每项含 `itemId`/`title`/`snippet`/`score` |
| `searchResults` | Array | 原始检索结果（`needSearchOnly=true` 时不调用 LLM，返回检索命中列表） |

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/ask \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "query": "客服收到升级失败问题应该怎么回答",
    "kbIds": ["<kbId>"],
    "topK": 8
  }'
```

#### 3.2.1 SSE 流式问答（v1.10 新增 POST 版，支持图文多图）

```
POST /ai-rag-service-java/rag/ask/stream
```

与 `POST /rag/ask` 共用请求体与管线，仅答案以 SSE 增量推送。事件类型：`text`（delta）/`references`（hits）/`done`（queryLogId + usage）/`error`（message）。

> 旧的 `GET /rag/ask/stream`（query/kbIds/topK 查询参数）保留兼容，但**无法传图片**；图文问答须用本 POST 端点。

**图文问答 cURL 示例（OCR + 知识库检索）**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/ask/stream \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "query": "这两张截图里的报错怎么解决",
    "images": [
      { "base64": "data:image/png;base64,iVBORw0KGgo..." },
      { "base64": "data:image/jpeg;base64,/9j/4AAQ..." }
    ],
    "imageMode": "ocr_rag",
    "needReferences": true
  }'
```

**只看图、不查库**：把 `imageMode` 设为 `image_only`、`query` 可留空（仅凭图片提问），答案会标注"未检索知识库"。

> **前置条件**：图文问答需服务端启用多模态能力。管理员可在 Web 聊天页的「问答设置」面板开启（`rag.ask.multimodal-enabled`），未开启时图片/OCR 被忽略、走纯文本链路。该开关支持页面配置（优先级高于配置文件默认值），属管理 UI 能力，不通过本对外 API 暴露；平台管理员亦需在模型管理页配置一个支持 vision 的多模态模型。

---

### 3.3 知识库列表

```
GET /ai-rag-service-java/rag/kbs
```

查询当前用户有权访问的知识库列表。

**请求参数**：

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `pageNo` | Integer | 否 | 1 | 页码 |
| `pageSize` | Integer | 否 | 20 | 每页条数 |
| `keyword` | String | 否 | - | 名称关键字 |
| `parentId` | Integer | 否 | 0 | 父文件夹 ID（0=根目录，不传默认根目录） |
| `kbType` | String | 否 | - | 知识库类型过滤（`team` / `personal` / `folder`）；历史 `project` 值保留兼容 |

**响应 `data`**：

```json
{
  "pageNo": 1,
  "pageSize": 20,
  "total": 5,
  "list": [
    {
      "id": "<kbId>",
      "kbCode": "ops_kb",
      "kbName": "运维知识库",
      "kbType": "team",
      "visibilityScope": "team",
      "status": "active",
      "ownerId": "2",
      "updatedAt": "2026-07-02T10:00:00"
    }
  ]
}
```

**cURL 示例**：

```bash
curl "https://your-rag-platform.com/ai-rag-service-java/rag/kbs?pageNo=1&pageSize=10" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

---

### 3.4 知识库详情

#### 3.4.1 按 code 查询（v1.5 推荐）🆕

```
GET /ai-rag-service-java/rag/kbs/by-code/{code}
```

按知识库编码（全局唯一，含 folder 类型）查询详情，无需关心 Snowflake ID。

#### 3.4.2 按 ID 查询（向后兼容）

```
GET /ai-rag-service-java/rag/kbs/{kbId}
```

**cURL 示例**：

```bash
# 按 code 查询（推荐）
curl "https://your-rag-platform.com/ai-rag-service-java/rag/kbs/by-code/ops_kb" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"

# 按 ID 查询（向后兼容）
curl "https://your-rag-platform.com/ai-rag-service-java/rag/kbs/<kbId>" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

响应 `data` 包含 `kbCode`、`kbName`、`kbType`、`description`、`visibilityScope`、`status`、`itemCount` 等字段。

> **编码规则**：`kbCode` 创建后**不可修改**。若需变更知识库标识，请新建知识库并迁移数据。

#### 3.4.3 创建知识库

```
POST /ai-rag-service-java/rag/kbs
```

**请求体**：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbCode` | String | **是** | 知识库编码，全局唯一，**创建后不可修改** |
| `kbName` | String | **是** | 知识库名称 |
| `kbType` | String | 否 | 类型：`team`（默认）/ `personal`；`folder` 为平台级文件夹节点（由文件夹创建接口生成，不经本接口创建）；历史 `project` 值保留兼容 |
| `teamId` | Long | `team` 时是 | 所属团队 ID（用户自建协作空间）；团队知识库必填且当前身份须为该团队成员（不传→400，非成员→403），个人知识库不传 |
| `description` | String | 否 | 描述 |
| `visibilityScope` | String | 否 | 可见性：`team` / `public` / `private` |
| `parentId` | Long | 否 | 父文件夹 ID，0 或不传 = 平台根目录 |

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/kbs \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "kbCode": "ops_kb",
    "kbName": "运维知识库",
    "kbType": "team",
    "teamId": 1001,
    "description": "运维团队共享知识库"
  }'
```

#### 3.4.4 更新知识库

```
PUT /ai-rag-service-java/rag/kbs/{kbId}
PUT /ai-rag-service-java/rag/kbs/by-code/{code}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbName` | String | 否 | 知识库名称 |
| `description` | String | 否 | 描述 |
| `visibilityScope` | String | 否 | 可见性 |
| `status` | String | 否 | 状态：`active` / `archived` |

> kbCode 不可修改。

#### 3.4.5 删除知识库

```
DELETE /ai-rag-service-java/rag/kbs/{kbId}
DELETE /ai-rag-service-java/rag/kbs/by-code/{code}
```

逻辑删除。存在文档时拒绝删除。

---

### 3.5 知识对象详情

```
GET /ai-rag-service-java/rag/items/{itemId}
```

按 ID 获取单个知识对象的基本信息（标题、类型、摘要等），不含分块内容。

**cURL 示例**：

```bash
curl "https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId>" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

响应 `data` 包含 `itemId`、`kbId`、`itemTitle`、`knowledgeType`、`sourceType`、`description`、`itemStatus` 等字段。

---

### 3.6 知识对象分块列表

```
GET /ai-rag-service-java/rag/items/{itemId}/chunks
```

获取知识对象的所有分块文本内容。

**cURL 示例**：

```bash
curl "https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId>/chunks" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

响应 `data` 为数组，每项包含 `chunkId`、`chunkNo`、`chunkText`、`chunkType` 等字段。

---

### 3.7 创建知识对象（文本模式）

```
POST /ai-rag-service-java/rag/items
Content-Type: application/json
```

通过 JSON 请求体直接传入文本内容，创建知识对象。适用于第三方系统通过 API 推送文本知识（如故障诊断结论自动沉淀）。

**请求体**：

```json
{
  "kbId": <kbId>,
  "itemTitle": "交换机升级失败排查指南",
  "knowledgeType": "document",
  "content": "当升级失败时，先检查镜像版本与设备型号是否匹配...",
  "contentType": "text/markdown",
  "description": "常见设备升级失败原因及解决方案",
  "tags": ["升级", "故障排查"],
  "metadata": {"source": "ai-ops"},
  "presetTemplate": "technical_design",
  "presetOverrides": {
    "chunkSize": 2000,
    "overlapSize": 200,
    "code_entity_extraction": {
      "enabled": true,
      "patterns": [
        {
          "pattern": "`([\\w/-]+\\.(java|xml|js|vue))`",
          "entity_type": "file_path",
          "extract_filename": true
        }
      ]
    },
    "cleaning_rules": {
      "inline_code": {"action": "keep_and_mark", "marker": "code_entity"},
      "separator_lines": {"action": "remove"}
    },
    "preserve_markers": ["✅", "⚠️", "❌"],
    "metadata_extraction": {
      "heading_path": {"enabled": true, "delimiter": " > "},
      "tags": {"from_heading": true, "custom_keywords": ["合同", "履约"]},
      "status_markers": {
        "patterns": [
          {"pattern": "✅.*", "value": "confirmed"},
          {"pattern": "⚠️.*", "value": "pending"}
        ],
        "field_name": "confidence"
      }
    }
  }
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbId` | Long | **是** | 目标知识库 ID。**v1.5 起可传 `kbCode` 替代** |
| `kbCode` | String | 否 | **v1.5 新增** 目标知识库编码，与 `kbId` 同时传时 code 优先 |
| `itemTitle` | String | **是** | 知识对象标题 |
| `knowledgeType` | String | **是** | 知识类型：`document` / `faq`（文本/文件模式，文件模式另含 `image`）；API 推送另接受 `incident` / `case` / `ticket`；`folder` 为目录节点，由文件夹接口生成 |
| `content` | String | **是** | 文本内容 |
| `contentType` | String | 否 | 内容类型：`text/plain` / `text/markdown`，默认 `text/plain` |
| `description` | String | 否 | 摘要描述 |
| `tags` | String[] | 否 | 标签列表 |
| `metadata` | Map | 否 | 扩展元数据（自由 key-value），写入 `kb_item.ext_attrs.metadata`。建议传 `{"source": "ai-ops"}` 标记数据来源。存储后在检索结果的 `metadata` 字段返回（需 `resultView=structured`） |
| `parentId` | Long | 否 | 父目录 ID |
| `presetTemplate` | String | 否 | **v1.1 新增：** 预设处理方案名称。全部可选值见 [附录 B.5](#b5-预设方案-presettemplate)。默认为 `general` |
| `presetOverrides` | Map | 否 | **v1.1 新增：** 自定义覆盖参数，可覆盖以下子配置（详情见下方 [附录 A：presetOverrides 参数说明](#附录a-presetoverrides-参数说明)） |
| `extAttrs` | Map | 否 | **v1.2 新增：** 业务扩展属性，合并写入 `kb_item.ext_attrs`。支持字段详见下表"extAttrs 支持字段"，通过 `filters.extAttrs` 过滤检索，在检索结果的 `typedAttributes` 中返回 |
| `decayModel` | String | 否 | **v1.6 新增：** 衰减函数类型：`EXP`（指数衰减，默认）/ `GAUSS`（高斯衰减）/ `LOGISTIC`（Logistic S 曲线衰减）/ `LINEAR`（线性衰减）/ `NONE`（不衰减），默认 `EXP` |
| `decayHalfLifeDays` | Integer | 否 | **v1.6 新增：** 半衰期（天），知识可信度衰减到 50% 所需天数，默认 `365` |
| `initialConfidence` | Double | 否 | **v1.6 新增：** 写入时调用方对知识质量的初始评估 [0, 1]，默认 `1.0` |
| `staleThreshold` | Double | 否 | **v1.6 新增：** staleness 判定阈值 [0, 1]，freshness 低于此值视为 `STALE`，默认 `0.2` |

#### extAttrs 支持字段

extAttrs 是调用方自管理的 JSON 扩展属性，无平台侧白名单限制。各调用方按自身业务定义字段，典型示例如下：

**平台推荐标准字段（通用知识治理）**：

| key | 类型 | 说明 | 示例 |
|---|---|---|---|
| `systemCode` | String | 系统标识 | `"ces"` |
| `docClass` | String | 逻辑知识类别 | `"fault_case"` / `"design_doc"` / `"test_case"` |
| `traceId` | String | 跨阶段追溯标识 | `"TRC-CES-ORDER-FILTER-2026"` |
| `version` | String | 业务文档版本号 | `"2.1"` |
| `versionStatus` | String | 版本状态 | `"active"` / `"draft"` / `"superseded"` / `"deprecated"` |
| `function` | String | 所属功能模块 | `"订单管理"` |
| `page` | String | 所属页面 | `"订单列表页"` |

**ai-ops 示例**：

| key | 类型 | 说明 | 示例 |
|---|---|---|---|
| `severity` | String | 严重级别（枚举） | `"high"` / `"medium"` / `"low"` |
| `module_name` | String | 所属模块名 | `"contract-service"` |
| `fault_case` | String | 故障类型标识 | `"network_disconnection"` |
| `root_cause` | String | 根本原因分类 | `"dns_resolution_failed"` |
| `affected_systems` | String[] | 影响系统列表 | `["order-system", "payment-system"]` |
| `confidence` | String | 置信度标记 | `"confirmed"` / `"pending"` / `"missing"` |

**需求管理示例**：

| key | 类型 | 说明 | 示例 |
|---|---|---|---|
| `system` | String | 系统标识 | `"CRM"` |
| `function` | String | 功能模块 | `"订单管理"` |
| `page` | String | 所属页面 | `"订单列表页"` |
| `story_point` | String | 故事点编号 | `"SP-CRM-001"` |

> extAttrs 子字段开放使用，无需平台侧注册。调用方入库时写入任意 JSON key-value，检索时通过 `filters.extAttrs` 过滤，`typedAttributes` 按 `returnFields` 返回。若过滤字段在实际数据中不存在，Qdrant/ES 自然为空命中，无数据泄漏风险。
>
> 对于通用型知识库场景，建议调用方优先使用上表标准键表达逻辑分类、追溯和版本状态，而不是为每个逻辑类别单独拆物理知识库。

> **`presetOverrides` 是提升召回准确度的核心入口**。技术文档建议开启 `code_entity_extraction` 和 `cleaning_rules.inline_code.keep_and_mark`，保护内联代码路径不被清洗破坏。带 emoji 状态标记的文档需传 `preserve_markers`。各参数详细说明见 [附录 A：presetOverrides 参数说明](#附录a-presetoverrides-参数说明)。

**响应 `data`**：

```json
{
  "itemId": "<itemId>",
  "taskCode": "PARSE_20260703_001",
  "status": "accepted"
}
```

| 字段 | 说明 |
|---|---|
| `itemId` | 新创建的知识对象 ID（Snowflake 字符串） |
| `taskCode` | 异步处理任务编码，可用于查询处理状态 |
| `status` | 任务受理状态，`accepted` 表示已受理 |

> 创建后异步执行解析 → 向量化 → 索引流程，可通过 `GET /ai-rag-service-java/rag/items/{itemId}` 查询 `parseStatus`、`vectorStatus`、`indexStatus` 字段跟踪处理进度。

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/items \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "kbId": <kbId>,
    "itemTitle": "交换机升级失败排查指南",
    "knowledgeType": "document",
    "content": "当升级失败时，先检查镜像版本与设备型号是否匹配..."
  }'
```

---

### 3.8 创建知识对象（文件模式）

```
POST /ai-rag-service-java/rag/items
Content-Type: multipart/form-data
```

通过 multipart 上传文件，创建知识对象。支持 PDF、Word、TXT、Markdown 等格式，单文件最大 300 MB（默认上限，可由 `RAG_UPLOAD_MAX_FILE_SIZE_MB` / `rag.upload.max-file-size-mb` 配置；2026-12-29 代码校准）。

**表单参数**：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbId` | Long | **是** | 目标知识库 ID。**v1.5 起可传 `kbCode` 替代** |
| `kbCode` | String | 否 | **v1.5 新增** 目标知识库编码，与 `kbId` 同时传时 code 优先 |
| `itemTitle` | String | **是** | 知识对象标题 |
| `knowledgeType` | String | **是** | 知识类型：`document` / `faq`（文本/文件模式，文件模式另含 `image`）；API 推送另接受 `incident` / `case` / `ticket`；`folder` 为目录节点，由文件夹接口生成 |
| `sourceType` | String | **是** | 来源类型：`upload` / `api_push` |
| `description` | String | 否 | 摘要描述 |
| `tags` | String | 否 | 标签列表，多个用逗号分隔（如 `"升级,故障排查"`） |
| `metadata` | String | 否 | 扩展元数据，JSON 字符串（如 `"{\"source\":\"ai-ops\"}"`） |
| `presetTemplate` | String | 否 | **v1.1 新增：** 预设处理方案名称。可选值同文本模式 |
| `presetOverrides` | String | 否 | **v1.1 新增：** 自定义覆盖参数，JSON 字符串。详细说明见 [附录 A](#附录a-presetoverrides-参数说明) |
| `file` | File | **是** | 上传的文件 |

> **注意**：`presetOverrides` 在 multipart/form-data 下传 **JSON 字符串**，不是 JSON 对象。例如 `-F 'presetOverrides={"chunkSize":2000}'`。

**响应 `data`**：同 [§3.7](#37-创建知识对象文本模式)。

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/items \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -F "kbId=<kbId>" \
  -F "itemTitle=设备升级手册" \
  -F "knowledgeType=document" \
  -F "sourceType=api_push" \
  -F "presetTemplate=technical_design" \
  -F 'presetOverrides={"chunkSize":2000,"code_entity_extraction":{"enabled":true,"patterns":[{"pattern":"`([\\w/-]+\\.(java|xml|js|vue))`","entity_type":"file_path","extract_filename":true}]}}' \
  -F "file=@/path/to/upgrade-guide.pdf"
```

---

### 3.9 更新知识对象

```
PUT /ai-rag-service-java/rag/items/{itemId}
Content-Type: application/json
```

更新知识对象的元数据或文本内容。更新后自动触发重新解析和索引。

**请求体**：

```json
{
  "itemTitle": "更新后的标题",
  "content": "更新后的文本内容...",
  "description": "更新后的描述"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `itemTitle` | String | 否 | 新标题 |
| `content` | String | 否 | 新文本内容（仅文本类对象可更新） |
| `description` | String | 否 | 新描述 |
| `contentType` | String | 否 | 内容类型 |
| `tags` | String[] | 否 | 新标签列表 |
| `decayModel` | String | 否 | **v1.6 新增：** 衰减函数类型：`EXP` / `GAUSS` / `LOGISTIC` / `LINEAR` / `NONE` |
| `decayHalfLifeDays` | Integer | 否 | **v1.6 新增：** 半衰期（天），默认 `365` |
| `initialConfidence` | Double | 否 | **v1.6 新增：** 初始可信度 [0, 1] |
| `staleThreshold` | Double | 否 | **v1.6 新增：** 过时判定阈值，默认 `0.2` |

> 至少传入一个需更新的字段。未传入的字段保持不变。

**响应 `data`**：更新后的知识对象详情，同 [§3.5](#35-知识对象详情)。

**cURL 示例**：

```bash
curl -X PUT https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId> \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{
    "itemTitle": "更新后的标题",
    "content": "更新后的内容..."
  }'
```

---

### 3.10 重建索引

```
POST /ai-rag-service-java/rag/items/{itemId}/reindex
```

触发知识对象的重新解析和索引。适用于内容已更新但索引未自动刷新的场景。

**响应 `data`**：

```json
{
  "itemId": "<itemId>",
  "taskCode": "REINDEX_20260703_001",
  "status": "accepted"
}
```

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId>/reindex \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

---

### 3.11 创建文件夹

```
POST /ai-rag-service-java/rag/items/folders
Content-Type: application/json
```

在知识库下创建子文件夹，支持多级嵌套。

**请求体**：

```json
{
  "kbId": "<kbId>",
  "name": "系统A",
  "parentId": "0"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbId` | String | 否 | 所属知识库 ID（Snowflake 字符串）。**v1.5 起可传 `kbCode` 替代** |
| `kbCode` | String | 否 | **v1.5 新增** 所属知识库编码，与 `kbId` 同时传时 code 优先 |
| `name` | String | **是** | 文件夹名称，最长 128 字符 |
| `parentId` | String | 否 | 父文件夹 ID，`"0"` 或空表示根目录 |

**响应 `data`**：

```json
{
  "itemId": "<itemId>",
  "itemTitle": "系统A",
  "knowledgeType": "folder",
  "parentId": null,
  "childrenCount": 0,
  "status": "active"
}
```

> `knowledgeType=folder` 的响应额外包含 `parentId` 和 `childrenCount` 字段。

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/items/folders \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"kbId":"<kbId>","name":"系统A","parentId":"0"}'
```

### 3.12 获取文件夹层级路径

```
GET /ai-rag-service-java/rag/items/{itemId}/paths
```

返回从根目录到当前节点父级的路径节点列表，前端可渲染面包屑导航。

**响应 `data`**：

```json
[
  { "itemId": "20001", "itemTitle": "线上运行系统", "knowledgeType": "folder", "parentId": null },
  { "itemId": "20002", "itemTitle": "系统A", "knowledgeType": "folder", "parentId": "20001" }
]
```

> 路径从根向叶子排列。若 itemId 本身就是根节点，返回空数组。

---

### 3.13 移动知识对象

```
PUT /ai-rag-service-java/rag/items/{itemId}/move
Content-Type: application/json
```

**v1.8 新增**：将知识对象移动到目标文件夹下，支持跨层级移动。

**请求体**：

```json
{
  "parentId": 0
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `parentId` | Long | 否 | 目标父文件夹 ID。传 `0` 或 `null` 表示移动到知识库根目录 |

**响应 `data`**：`null`（成功时无返回值）。

**cURL 示例**：

```bash
curl -X PUT https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId>/move \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"parentId": 0}'
```

---

### 3.14 重命名知识对象

```
PUT /ai-rag-service-java/rag/items/{itemId}/rename
Content-Type: application/json
```

**v1.8 新增**：修改知识对象的标题名称，不影响已索引的内容。

**请求体**：

```json
{
  "itemTitle": "新标题名称"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `itemTitle` | String | **是** | 新的知识对象标题，最长 256 字符 |

**响应 `data`**：`null`（成功时无返回值）。

**cURL 示例**：

```bash
curl -X PUT https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId>/rename \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"itemTitle": "新版升级排查手册"}'
```

---

### 3.15 删除知识对象

```
DELETE /ai-rag-service-java/rag/items/{itemId}
```

**v1.8 新增**：删除指定的知识对象，同时清理对象存储中的文件、ES 中的索引数据。

**路径参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `itemId` | String | **是** | 知识对象 ID（19 位 Snowflake ID 字符串） |

**响应 `data`**：`null`（成功时无返回值）。

**cURL 示例**：

```bash
curl -X DELETE https://your-rag-platform.com/ai-rag-service-java/rag/items/<itemId> \
  -H "Authorization: Bearer sk-rag-xxxxxxxx"
```

---

### 3.16 创建知识库文件夹

```
POST /ai-rag-service-java/rag/kbs/folders
Content-Type: application/json
```

在平台级目录中创建文件夹，用于将知识库按团队/系统/项目分组归档，支持多级嵌套。

**请求体**：

```json
{
  "kbCode": "sys_a_folder",
  "name": "系统A团队",
  "parentId": "0"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `kbCode` | String | **是** | **v1.5 变更** 文件夹编码，全局唯一（含 folder 类型）。必填 |
| `name` | String | **是** | 文件夹名称，最长 128 字符 |
| `parentId` | String | 否 | 父文件夹 ID，`"0"` 或空表示在平台根目录 |

**响应 `data`**：

```json
{
  "kbId": "<kbId>",
  "kbName": "系统A团队",
  "kbType": "folder",
  "parentId": null,
  "childrenCount": 0,
  "status": "active"
}
```

> `kbType=folder` 表示这是一个文件夹而非普通知识库。响应额外包含 `parentId` 和 `childrenCount` 字段。

**cURL 示例**：

```bash
curl -X POST https://your-rag-platform.com/ai-rag-service-java/rag/kbs/folders \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"kbCode":"sys_a_folder","name":"系统A团队","parentId":"0"}'
```

---

### 3.17 获取知识库文件夹层级路径

#### 按 code 查询（v1.5 推荐）🆕

```
GET /ai-rag-service-java/rag/kbs/by-code/{code}/paths
```

#### 按 ID 查询（向后兼容）

```
GET /ai-rag-service-java/rag/kbs/{kbId}/paths
```

> **v1.5 变更**：新增按 code 查询端点。推荐外部调用方使用 `by-code/{code}/paths`，无需关心 Snowflake ID。

返回从平台根目录到当前知识库文件夹的路径节点列表，前端可渲染面包屑导航。

**响应 `data`**：

```json
[
  { "kbId": "30001", "kbName": "线上运行系统", "kbType": "folder", "parentId": null },
  { "kbId": "30002", "kbName": "系统A团队", "kbType": "folder", "parentId": "30001" }
]
```

> 路径从根向叶子排列。若 kbId 本身就是根节点，返回空数组。

**查询某文件夹下的子知识库**：

```
GET /ai-rag-service-java/rag/kbs?parentId={folderId}
```

传入 `parentId` 参数即可过滤该文件夹下的所有子知识库和子文件夹。

---

### 3.18 FAQ 管理

FAQ 是与知识库平级的知识类型，用于管理结构化问答对。

#### 3.18.1 查询 FAQ 列表

```
GET /ai-rag-service-java/rag/faqs?kbId={kbId}&productLine=CES&faqCategory=功能咨询
```

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| kbId | Long | | 知识库 ID |
| productLine | String | | 产品线：CES/ECP/SMB |
| faqCategory | String | | 分类：功能咨询/故障排查/流程指引/其他 |

三个参数均可选，组合使用。

#### 3.18.2 创建 FAQ

```
POST /ai-rag-service-java/rag/faqs
```

```json
{
  "kbId": 123456789,
  "productLine": "CES",
  "faqCategory": "功能咨询",
  "question": "如何申请退货？",
  "questionAlias": "怎么退货;退货流程",
  "answer": "请登录系统后，在订单详情页点击「申请退货」按钮...",
  "answerSteps": "1. 登录\n2. 订单详情\n3. 申请退货",
  "visibilityScope": "public"
}
```

#### 3.18.3 批量导入 FAQ

```
POST /ai-rag-service-java/rag/faqs/batch-import
```

请求体为 FAQ 对象数组（同创建接口）。

```json
[
  { "kbId": 123, "question": "...", "answer": "..." },
  { "kbId": 123, "question": "...", "answer": "..." }
]
```

返回：

```json
{
  "code": "200",
  "data": {
    "total": 100,
    "success": 98,
    "fail": 2,
    "errors": ["[问题A] 字段校验失败"]
  }
}
```

#### 3.18.4 查询/更新/删除 FAQ

```
GET    /ai-rag-service-java/rag/faqs/{faqId}    → 详情
PUT    /ai-rag-service-java/rag/faqs/{faqId}    → 更新
DELETE /ai-rag-service-java/rag/faqs/{faqId}    → 删除
```

---

### 3.19 结构化数据推送（API Key 鉴权）

供 CRM / 工单等外部业务系统将结构化知识推送到 `api_push` 类型数据源。**该路径不走用户会话与跨系统 Token**，由控制器独立完成 API Key 校验与限流。

```
POST /ai-rag-service-java/rag/api-push/{sourceId}/items
X-API-Key: sk-rag-xxxxxxxx   # 需 api:push scope
Content-Type: application/json
```

- 鉴权头：`X-API-Key`；要求 scope `api:push`。
- 限流：单 Key 每 60 秒窗口最多 60 次推送。
- 已从 `SaTokenConfig` / `CrossSystemAuthInterceptor` 放行清单排除。

PRD 结构化数据发布走另一条路径（跨系统 Token + KB 发布授权），见 [PRD 接入说明](prd-source-http.md)。

### 3.20 Service Token 换取与身份

跨系统调用需先用 client 凭据换取短期 JWT，再以 Bearer 方式调用普通接口。

```
POST /ai-rag-service-java/rag/auth/service-token/exchange
Content-Type: application/json

{
  "clientId": "<平台分配>",
  "clientSecret": "<平台分配>",
  "externalUserId": "<接入方的具体用户ID>"
}
```

| 字段 | 必填 | 说明 |
|------|------|------|
| clientId | 是 | 平台分配的接入系统标识 |
| clientSecret | 是 | 平台分配的密钥 |
| externalUserId | 是 | 接入方侧的具体用户 ID；`internalUserId` 由平台**权威解析**，调用方不可自报 |

- 默认关闭，需 `rag.cross-system.service-token-exchange-enabled=true` 开启；默认有效期 300 秒。
- token claims：`subject` / `actor`（`actorType` / `actorId` / `delegationMode`）/ `scope`（`kb:<id>`）/ `keyId` / `tokenType=svc-short` / `iat/nbf/exp`。
- 调用普通接口：`Authorization: Bearer <token>`。
- 撤销绑定 key：`DELETE /ai-rag-service-java/rag/api-keys/{keyId}`——撤销后依赖该 key 的 token 立即失效。
- 当前身份：`GET /ai-rag-service-java/rag/auth/userinfo`。

> **数字员工 / 双主体**：`actorType/actorId/delegationMode` 由接入方按中台契约在平台侧 `externalIdentities` 配置中权威声明，调用方换 token 时**不能自报** actor。中台只消费该声明做问答隔离键与审计归因。详见 [MCP API §2.4](mcp-api.md)。

### 3.21 新版本定时生效（排期发布）

文档新版本可提前上传、到指定时刻自动切换生效。仅作用于**已存在文档的新版本**（初次上传不支持）。

**设置排期**：在以下两个更新接口携带 `effectiveAt`：

```
PUT /ai-rag-service-java/rag/items/{itemId}          # multipart 文件替换
POST /ai-rag-service-java/rag/items                   # API 文本更新（命中已存在 sourceRef 时）
effectiveAt = "yyyy-MM-dd HH:mm:ss"，必须严格晚于当前时刻
```

- 仅作者 / 管理员可设置；格式错误返回 `BAD_REQUEST`，非授权返回 `FORBIDDEN`，不静默降级为立即生效。
- 设置后：`current_version` 前进、`effective_version` 保持旧值；新版本 chunk 写 `is_effective=0`，到点前旧版本继续对外服务。
- 到点由 `ScheduledVersionEffectiveScheduler` 每 30s 扫描，CAS 投递 ROLLBACK 翻转三处索引的 `is_effective`，并失效旧检索缓存。
- 未生效版本仅作者 / 管理员可通过 `GET /rag/items/{itemId}/versions/{versionNo}/raw-content` 预览。

**相关端点**：

```
GET  /ai-rag-service-java/rag/items/{itemId}/versions        # 版本列表（含 effectiveAt/effectiveState）
POST /ai-rag-service-java/rag/items/{itemId}/versions/{versionNo}/cancel-schedule   # 取消未到点排期
POST /ai-rag-service-java/rag/items/{itemId}/rollback        # 回滚到历史版本
```

`effectiveState`：`scheduled`（待生效）/ `fired`（已生效）/ `canceled`（已取消）/ 空（立即生效）。

### 3.22 知识导出

```
GET /ai-rag-service-java/rag/export
```

将知识库内容导出（用于备份 / 迁移 / 离线分析）。参数与导出格式以 KB 配置为准。

### 3.23 元数据与系统能力

```
GET /ai-rag-service-java/rag/metadata/capabilities    # 平台能力声明：可配置元数据字段、枚举、约束
GET /ai-rag-service-java/rag/system/models            # 模型注册表
GET /ai-rag-service-java/rag/system/presets           # 分块/清洗预设
GET /ai-rag-service-java/rag/system/search-stats      # 检索统计
GET /ai-rag-service-java/rag/system/search-quality    # 检索质量指标
```

接入方在写入自定义元数据前，应先查 `capabilities` 了解平台允许的字段与类型。

### 3.24 评测接口

评测闭环：从问答日志生成候选 → 建数据集 → 跑任务 → 看结果 / 门禁结论。评测有 `id` / `anchor` / `answer` 三种模式，answer 模式用独立 judge 评估忠实度 / 相关度。

```
GET  /ai-rag-service-java/rag/eval/datasets                       # 评测集列表
POST /ai-rag-service-java/rag/eval/datasets                       # 创建评测集
GET  /ai-rag-service-java/rag/eval/datasets/{id}/cases            # 用例列表
GET  /ai-rag-service-java/rag/eval/tasks                          # 任务列表
POST /ai-rag-service-java/rag/eval/tasks                          # 创建任务
GET  /ai-rag-service-java/rag/eval/tasks/{id}/results             # 结果
GET  /ai-rag-service-java/rag/eval/tasks/{id}/compare-baseline    # 与基线对比
GET  /ai-rag-service-java/rag/eval/tasks/{taskId}/gate-verdict    # 门禁结论（只上报不阻断）
```

详见 [评测指南](evaluation-guide.md)。

### 3.25 Webhook 订阅

平台向接入方主动推送事件（入库完成、审核结果、任务失败等），接入方需提供可公网访问的 HTTPS 端点并实现签名校验。

```
GET    /ai-rag-service-java/rag/webhook/subscriptions                  # 订阅列表
POST   /ai-rag-service-java/rag/webhook/subscriptions                  # 创建订阅
PUT    /ai-rag-service-java/rag/webhook/subscriptions/{subscriptionId} # 更新
DELETE /ai-rag-service-java/rag/webhook/subscriptions/{subscriptionId} # 删除
POST   /ai-rag-service-java/rag/webhook/subscriptions/{subscriptionId}/test  # 测试投递
GET    /ai-rag-service-java/rag/webhook/dead-letters                   # 死信队列
GET    /ai-rag-service-java/rag/webhook/event-types                    # 事件类型清单
```

详见 [扩展体系](extension-guide.md)。

### 3.26 异步任务与进度

知识入库 / 重建索引 / 回滚等均为异步任务，通过以下接口跟踪状态：

```
GET  /ai-rag-service-java/rag/tasks/{taskCode}                    # 任务详情
GET  /ai-rag-service-java/rag/tasks/{taskCode}/stages             # 阶段明细
GET  /ai-rag-service-java/rag/tasks/documents/{itemId}/progress   # 文档处理进度
POST /ai-rag-service-java/rag/tasks/{taskCode}/retry             # 重试失败任务
```

> **非对外端点**：`/internal/rag/**` 为平台内部回调（Python Worker、组织用户同步、离职处理等），不对外开放；管理后台的审核 / 团队 / 模型配置 / 通知等 UI 端点接入方一般无需调用，完整清单见 [对外 API 总览 §3.10](external-api.md)。

---

## 4. 注意事项

### 4.1 ID 精度

所有 ID 字段（`itemId`、`kbId`、`chunkId` 等）均为 Snowflake 19 位长整型，后端已序列化为字符串。JS 端直接当字符串处理，不要用 `Number()` 转换，否则会精度丢失。

### 4.2 权限过滤

检索结果已按当前身份权限过滤，调用方无需额外处理。若命中数为 0，检查：
1. Bearer 凭证（`sk-rag-` API Key 或 HS256 JWT）是否有效、绑定身份是否正确
2. 该身份是否对目标知识库有访问权限
3. 知识库中是否确实存在相关内容

### 4.3 健康检查

无需鉴权的健康检查端点：

```
GET /ai-rag-service-java/actuator/health
```

返回服务状态、数据库连接等基本信息，可用于探活和排障。

### 4.4 MCP vs HTTP

| | MCP（推荐） | HTTP |
|---|---|---|
| 适用场景 | AI Agent 自动调用 | 传统应用手动调用 |
| 工具发现 | 自动（`tools/list`） | 需查阅文档 |
| 参数校验 | 协议自动校验 | 自行处理 |
| 接入方式 | SDK 或 HTTP JSON-RPC | REST API |
| 点此查阅 | [MCP API 参考](mcp-api.md) | 本文档 |

---

## 附录 A：presetOverrides 参数说明

`presetOverrides` 在创建知识对象（§3.7、§3.8）时通过 JSON 传入，允许针对特定文档微调处理参数。所有子配置均可选，不传则使用知识库默认配置。

### A.1 分块参数

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `chunkSize` | Integer | 1000 | 分块最大字符数 |
| `overlapSize` | Integer | 100 | 相邻块之间的重叠字符数 |
| `chunkSeparator` | String | `\n\n` | 分块分隔符 |
| `chunkStrategy` | String | `general` | 分片策略：`general`（通用，实际映射 title 策略：按标题分块）/ `faq`（FAQ 问答对）/ `table_first`（表格优先）/ `whole_document`（v1.2 新增：整文档不拆分，一文档一向量）。注意：策略标识 `title`/`paragraph` 可通过 `chunkStrategy` 传入，对应 Python 侧策略映射 |

### A.2 清洗规则 `cleaning_rules`

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `inline_code.action` | String | `keep_and_mark` | 对内联代码 `` `code` `` 的处理方式：`keep_and_mark`（保留并标记）/ `remove`（移除反引号，文本不保留） |
| `inline_code.marker` | String | `code_entity` | 内联代码标记名，作为 chunk 元数据写入 |
| `emoji_markers.action` | String | `keep_and_mark` | 对 emoji 标记的处理方式：`keep_and_mark`（保留并标记）/ `remove`（移除） |
| `separator_lines.action` | String | `remove` | 对 Markdown 分隔线 `---` 的处理：`remove`（移除）/ `keep`（保留） |
| `preserve_markers` | String[] | `["✅","⚠️","❌"]` | 清洗阶段保留的字符白名单（不在 `cleaning_rules` 内，与它平级） |

### A.3 代码实体提取 `code_entity_extraction`

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `enabled` | Boolean | `false` | 是否启用 |
| `patterns` | Array | `[]` | 正则匹配规则数组 |

`patterns` 每项结构：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `pattern` | String | 是 | 正则表达式（匹配 inline code 内容） |
| `entity_type` | String | 是 | 实体类型：`file_path` / `class_name` / `table_name` |
| `extract_filename` | Boolean | 否 | 是否从路径中提取纯文件名 |
| `extract_package` | Boolean | 否 | 是否提取包名 |
| `extract_module` | Boolean | 否 | 是否提取顶层模块名 |

### A.4 元数据提取 `metadata_extraction`

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `heading_path.enabled` | Boolean | `false` | 是否为每个 chunk 生成完整标题路径 |
| `heading_path.delimiter` | String | ` > ` | 标题层级分隔符 |
| `tags.from_heading` | Boolean | `false` | 是否从标题提取关键词作为标签 |
| `tags.custom_keywords` | String[] | `[]` | 预定义关键词列表 |
| `status_markers.patterns` | Array | `[]` | 状态标记正则列表：`[{"pattern": "✅.*", "value": "confirmed"}]` |
| `status_markers.field_name` | String | `confidence` | 状态字段名 |

### A.5 完整示例

```json
{
  "kbId": <kbId>,
  "itemTitle": "技术设计文档",
  "knowledgeType": "document",
  "content": "...",
  "presetTemplate": "technical_design",
  "presetOverrides": {
    "chunkSize": 2000,
    "overlapSize": 200,
    "cleaning_rules": {
      "inline_code": {"action": "keep_and_mark", "marker": "code_entity"},
      "separator_lines": {"action": "remove"}
    },
    "preserve_markers": ["✅", "⚠️", "❌"],
    "code_entity_extraction": {
      "enabled": true,
      "patterns": [
        {
          "pattern": "`([\\w/-]+\\.(java|xml|js|vue))`",
          "entity_type": "file_path",
          "extract_filename": true,
          "extract_module": true
        },
        {
          "pattern": "`([A-Z][a-zA-Z]+(ServiceImpl|Controller))`",
          "entity_type": "class_name"
        }
      ]
    },
    "metadata_extraction": {
      "heading_path": {"enabled": true, "delimiter": " > "},
      "tags": {"from_heading": true, "custom_keywords": ["合同", "履约", "审批"]},
      "status_markers": {
        "patterns": [
          {"pattern": "✅.*", "value": "confirmed"},
          {"pattern": "⚠️.*", "value": "pending"},
          {"pattern": "❌.*", "value": "missing"}
        ],
        "field_name": "confidence"
      }
    }
  }
}
```

---

## 2.1.3 通用图谱分析查询（V1.9）

```http
POST /ai-rag-service-java/rag/graph-query
Content-Type: application/json
```

该接口在一个已授权知识库内进行**只读**图谱分析。不会创建或改写知识对象、版本、Chunk、图节点、关系、任务或索引。调用方仅访问 Java 控制面，不能调用 Python 内部接口、Neo4j 或提交 Cypher。服务端先完成单 KB 授权与敏感范围校验；拒绝时不会调用图处理、正文检索或摘要模型。

**请求字段（完整白名单）**

| 字段 | 类型 | 必填 | 默认值/范围 | 说明 |
|---|---|---:|---|---|
| `query` | string | 是 | 1–500 | 自然语言问题、稳定实体标识、实体名称或本次只读分析文本。|
| `kbId` | string | 是 | 单一已授权 KB | 不支持跨 KB。|
| `sourceKind` | string | 否 | 缺省自动选源；`declared` / `inferred` / `all` | V1.11 起缺省时服务端自动优先已同步成功的声明式关系（并自动取命名空间），否则回退自动抽取图；显式传参保持原语义。`all` 分别返回两个来源分区，并非混合图。|
| `sourceNamespace` | string | 条件必填 | 1–64 | 自动选源时由服务端填充；显式 `declared`、`all` 时必填，只限制 declared 分区；inferred-only 不传。|
| `scope` | string | 否 | `knowledge_base`；`knowledge_base` / `related_history` | 兼容别名。`related_history` 等价于未显式 goal 时的同名目标；与 `analysisGoal` 冲突时返回 400。|
| `analysisGoal` | string | 否 | `general_qa`；`related_history` / `impact_range` / `general_qa` | 兼容 `impact`、`general`。服务端据此选择受控排序、输出和正文补充范围；不扩大权限或图查询能力。|
| `audienceRole` | string | 否 | `general`；`product` / `developer` / `tester` / `operations` / `general` | 调整已返回 declared 复核项的服务端排序/呈现；不会改变权限、事实、证据或遍历范围。|
| `mode` | string | 否 | `hybrid`；`graph_only` / `hybrid` | 省略时执行受单 KB 约束的正文补充；显式 `graph_only` 不执行正文检索；`hybrid` 的正文结果仅出现在 `ragSupplement`。前端工作台会显式传 `graph_only`，不改变 API 省略默认值。|
| `needAnswer` | boolean | 否 | `true` | 请求来源专属受控摘要；关闭后对应分区状态为 `not_requested`。|
| `needEvidence` | boolean | 否 | `true` | 控制是否读取并返回该来源关联的最小化正文材料。|
| `maxHops` | integer | 否 | `2`，1–3 | 固定服务端模板的最大跳数。|
| `nodeLimit` | integer | 否 | `100`，1–200 | 每个来源分区的节点硬上限。|
| `edgeLimit` | integer | 否 | `200`，1–400 | 每个来源分区的关系硬上限。|
| `pathLimit` | integer | 否 | `50`，1–100 | 每个来源分区的路径硬上限。|
| `evidenceLimit` | integer | 否 | `20`，1–50 | 每个来源分区的正文材料硬上限。|
| `allowedRelations` | string[] | 否 | 最多 100 项，每项 1–64 | 仅作为 declared 关系白名单的额外收紧条件；空数组不扩大范围；inferred 不使用。|

调用方不能传入 Cypher、Neo4j 内部 ID、图标签/属性、遍历方向或路径表达式、数据库参数、跨 KB 条件、模型设置或自定义提示词。非法枚举、冲突的 `scope/analysisGoal`、缺失 namespace 或超出范围时返回参数错误。

**响应 `data` 字段（完整嵌套结构）**

| 路径 | 类型 | 子字段白名单/语义 |
|---|---|---|
| `plan` | object | `intent`、`sourceKind`、`sourceNamespace`、`scope`、`analysisGoal`、`audienceRole`、`mode`、`policy`、`candidates[]`、`selectedEntity`、`unresolvedTerms[]`、`limits`。`policy` 是服务端实际 `analysisGoal/audienceRole` 策略；`limits` 仅为 `maxHops/nodeLimit/edgeLimit/pathLimit/evidenceLimit`。|
| `sourceResults` | object | 仅 `declared`、`inferred` 两个可空对象。`sourceKind=all` 时此字段为权威结果，两个对象从不合并。|
| `sourceResults.declared` | object | `sourceKind`、`sourceNamespace`、`referenceOnly=false`、`candidates[]`、`selectedEntity`、`unresolvedTerms[]`、`graph`、`evidence[]`、`impactSummary`、`referenceImpact`（空对象）、`answer`、`answerStatus`、`warnings[]`。仅 `analysisGoal=impact_range` 时 `impactSummary` 才可为有效复核清单；其他目标不得产生影响结论。|
| `sourceResults.inferred` | object | `sourceKind`、`sourceNamespace`（空）、`referenceOnly=true`、`candidates[]`、`selectedEntity`、`unresolvedTerms[]`、`graph`、`evidence[]`、`impactSummary`（空）、`referenceImpact`、`answer`、`answerStatus`、`warnings[]`。|
| `candidates[]` / `selectedEntity` | object | declared：`externalId/externalType/name/status/version/sourceRef/matchMethod/matchLength/sourceKind`；inferred：`name/entityType/description/matchMethod/matchLength/sourceKind`。候选不唯一时不继续遍历或生成摘要。|
| 分区 `graph` | object | `nodes[]`、`edges[]`、`paths[]`、`graphText`、`truncated`。declared 节点仅 `externalId/externalType/name/status/version/sourceRef/sourceKind/sourceNamespace`，边仅 `id/fromExternalId/toExternalId/relation/sourceKind/sourceNamespace/version/sourceRef/evidenceRef`；inferred 节点仅 `id/name/entityType/description/sourceKind`，边仅 `id/fromName/fromType/toName/toType/relation/sourceKind`；路径仅 `entityIds[]/edges[]/hop/sourceKind`。declared 路径实体引用 `externalId`，inferred 路径实体引用节点 `id`；所有 `id` 仅为稳定展示/关联键，不是 Neo4j 内部 ID。路径只包含本来源事实。|
| 分区 `evidence[]` | array | `sourceKind/anchored/itemId/chunkId/title/snippet/sourceRef/version/status/pathEntityIds[]`。declared 仅 `anchored=true` 是可追溯正文证据；`anchored=false` 只标记图实体/关系尚无正文锚点，不能作为历史正文、摘要证据或确认影响依据。inferred 是自动抽取图关联的正文参考材料。|
| `impactSummary` | object | 仅 declared 且 `analysisGoal=impact_range` 时可为有效复核清单：`anchorExternalId/partial/totalReviewCount/directReviewItems[]/indirectReviewItems[]/contextItems[]`。每个复核项仅 `externalId/externalType/name/tier/depth/reason/anchored/representativePath[]/rationales[]`，每项 rationale 仅 `relations[]/pathEntityIds[]`。`DIRECT`、`INDIRECT`、`CONTEXT` 均是建议复核，而非必然影响。|
| `referenceImpact` | object | 仅 inferred：`anchorName`、`partial`、`referenceOnly=true`、`sourceKind=inferred`、`referenceItems[]`；每项仅 `name`、`entityType`、`depth`、`reason`、`representativePath[]`、`sourceKind=inferred`、`referenceOnly=true`。它只表示自动抽取图的关联参考线索，不是确认关系或确认影响。|
| 分区 `answer` / `answerStatus` | string | 状态仅 `not_requested`、`skipped_unresolved`、`unavailable`、`llm_generated`、`deterministic_fallback`。declared 与 inferred 的事实、证据和摘要提示严格来源隔离。|
| `ragSupplement` | object | `sourceKind=rag_supplement`、`referenceOnly=true`、`scope=single_authorized_kb`、`searchResults[]`、`emptyReason`、`disclaimer`。`searchResults[]` 使用既有 `SearchHitVO` 字段白名单，只是当前授权 KB 的阅读补充。|
| 顶层 `graph/evidence/impactSummary/answer/answerStatus/searchResults` | 兼容字段 | 单来源请求投影对应来源；`all` 时为空/默认，调用方应读取 `sourceResults`，不可将顶层字段理解为两来源融合。|
| `warnings` | string[] | 受控歧义、空路径、未锚定、截断、降级与处理状态说明。|

**边界说明：** `impact_range` 仅在 declared 中提供直接/间接/字段上下文的复核清单；`general_qa` 解释有界图事实而不承诺影响；`related_history` 仅复用已返回 declared 路径锚定的正文，未定位唯一实体或没有锚点时不回退全库检索。`hybrid` 仅对 `impact_range` 与 `general_qa` 在当前已授权 KB 内执行受限正文补充。

声明式关系、自动抽取参考线索和正文检索补充不能相互升级或混用：可追溯关系事实只可来自 declared；仅 `analysisGoal=impact_range` 的 `impactSummary` 是待复核影响范围，不能视作确认影响；inferred 永远是 `referenceOnly`；`ragSupplement` 不构成图谱关系或图谱证据。功能关闭、空路径与处理失败是不同状态；处理面故障不得被伪装为无路径。

## 2.1.4 图谱实体名补全（V1.11）

```http
GET /ai-rag-service-java/rag/graph-query/entities?kbId=2131759330750529537&keyword=订单
```

只读端点，供前端预设问法做实体补全。复用 `graph-query` 同一套单 KB 授权与敏感范围校验，不暴露 Cypher 或图库内部标识。

| 参数 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `kbId` | Long | 是 | 单一已授权知识库 ID |
| `keyword` | string | 否 | 实体名关键字，空时返回前 50 个实体 |

返回 `data.entities[]`，每项含 `name`、`type`、`sourceKind`（`inferred` / `declared`）；图服务关闭或失败时降级为空数组，不阻断调用。声明式关系导入流程见[声明式关系导入指南](relationship-source-import-guide.md)。

## 附录 B：枚举值速查

### B.1 检索模式

| 值 | 说明 |
|---|---|
| `hybrid` | 多路融合（向量 + BM25 + 标题），LLM 再排序，**推荐** |
| `vector` | 纯向量语义检索 |
| `keyword` | 纯 BM25 关键词全文检索 |
| `title_tag` | 标题匹配检索 |

### B.2 知识类型 `knowledgeType`

| 值 | 说明 |
|---|---|
| `document` | 普通文档 |
| `faq` | FAQ 问答对 |
| `folder` | 知识库内文件夹 |
| `image` | 图片对象 |
| `incident` | 事故单（API 推送接受） |
| `case` | 案例单（API 推送接受） |
| `ticket` | 工单（API 推送接受） |

### B.3 来源类型 `sourceType`

| 值 | 说明 |
|---|---|
| `upload` | 页面/API 上传文件 |
| `manual_input` | 手动输入文本 |
| `api_push` | 第三方系统 API 推送 |
| `feishu` | 飞书文档 |
| `confluence` | Confluence 页面 |
| `url_import` | 单个公开 HTTP/HTTPS URL 导入（仅文本/HTML；服务端受控抓取） |
| 其他 | 通过连接器扩展点接入的自定义类型（由 `GET /rag/data-sources/connectors` 返回） |

### B.4 分块类型 `chunkType`

| 值 | 说明 |
|---|---|
| `text` | 普通文本段落 |
| `table` | 表格行 |
| `faq` | FAQ 问答对 |
| `title` | 标题 |
| `image` | 图片描述 |
| `code` | 代码块 |
| `semantic` | 语义块 |
| `policy_clause` | 政策条款 |

### B.5 预设方案 `presetTemplate`

| 值 | 名称 | 适用场景 | 典型 chunkSize | 策略 |
|---|---|---|---|---|
| `general` | 通用文档（默认） | 未指定或通用文档，使用知识库默认配置 | — | — |
| `technical_design` | 技术设计文档 | 技术方案、设计文档、架构说明，侧重结构化标题检索 | 800 | `title` |
| `prd` | PRD/需求文档 | 产品需求文档，侧重语义理解和标题导航 | 600 | `title` |
| `faq` | FAQ/问答对 | FAQ 文档，QA 对精准分割，关键词精准匹配 | 500 | `faq` |
| `table` | 表格/数据密集文档 | 数据表格、统计报表，BM25 权重优先 | 600 | `table_first` |
| `long_text` | 长文本/规范制度 | 手册、规范、制度等长文档，大分片+大候选集 | 1200 | `title` |
| `code` | 代码文档 | 源代码文件，BM25 优先，宽松清洗 | 1000 | `general` |
| `customer_requirement` | 客户需求文档 | 客户访谈、需求收集，语义保真优先 | 500 | `paragraph` |
| `error_code` | 错误码/故障手册 | 错误码、故障排查文档，关键词精准匹配 | 400 | `title` |
| `meeting` | 会议纪要 | 会议记录、讨论纪要，向量语义理解为主 | 500 | `paragraph` |

---

## 附录 C：扩展字段速查索引

本附录汇总所有"不是简单标量类型"的字段（Map、Array<Object>），让调用方无需翻阅多处即可了解全局可用参数。

### C.1 检索请求扩展字段（`POST /ai-rag-service-java/rag/search`）

| 字段 | 类型 | 用途 | 详情 |
|---|---|---|---|
| `filters` | Map | 过滤条件，详见 §3.1 [filters 支持字段](#filters-支持字段) | keys: `knowledgeTypes` / `tags` / `status` / `visibility` / `createdAtRange` / `updatedAtRange` / `extAttrs` |
| `exclude` | Map | **v1.3 新增** 排除过滤，详见 §3.1 | keys 同 `filters`，与 `filters` 为 AND，内部 AND |
| `sortBy` | Array\<Object\> | 排序策略，详见 §3.1 [sortBy 支持字段](#sortby-支持字段) | 每项 `{"field": "...", "order": "asc\|desc"}`，field 白名单: `score` / `rerankScore` / `updatedAt` / `createdAt` / `verified` / `referenceCount` |
| `returnFields` | String[] | 返回字段裁剪，详见 §3.1 参数表 | 支持点号嵌套路径如 `"typedAttributes.severity"` |

### C.2 创建/写入请求扩展字段（`POST/PUT /ai-rag-service-java/rag/items`）

| 字段 | 类型 | 用途 | 详情 |
|---|---|---|---|
| `metadata` | Map | 自由 key-value 元数据，写入 `kb_item.ext_attrs.metadata` | 建议传 `{"source": "ai-ops"}` 标记来源。存储后检索 `metadata` 字段返回（需 `resultView=structured`） |
| `extAttrs` | Map | 业务扩展属性，写入 `kb_item.ext_attrs`，详见 §3.7 [extAttrs 支持字段](#extattrs-支持字段) | 开放字段，调用方按业务自行定义。检索时通过 `filters.extAttrs` 过滤，`typedAttributes` 按 `returnFields` 返回 |
| `presetOverrides` | Map | 覆盖预设模版参数，详见 [附录 A](#附录a-presetoverrides-参数说明) | 子字段: `chunkSize` / `overlapSize` / `chunkStrategy` / `cleaning_rules` / `code_entity_extraction` / `metadata_extraction` / `preserve_markers` 等 |
| `presetTemplate` | String | 选择预设模版，详见 [附录 B.5](#b5-预设方案-presettemplate) | 10 个枚举: `general` / `technical_design` / `prd` / `faq` / `table` / `long_text` / `code` / `customer_requirement` / `error_code` / `meeting` |

### C.3 检索响应扩展字段（`SearchHitVO`）

| 字段 | 类型 | 出现条件 | 详情 |
|---|---|---|---|
| `typedAttributes` | Map | `resultView=structured` | `kb_item.ext_attrs` 中调用方声明的 `returnFields` 字段 |
| `metadata` | Map | `resultView=structured` | 检索元数据，含 `recall_sources`（如 `["vector","keyword"]`）、`versionNo`（索引版本号）、`matchReasons`（v1.7：各召回源加权得分、hitCount、multiHitBonus）、`contextWindow`（v1.7.1：上下文扩展信息 `{expansionMode, sectionTitle, returnedChunks, matchedChunkNo}`）；关系增强候选额外且仅可返回 `source="relationship"`、`anchor`、`relation`、`hop`、`path`，完整白名单见字段字典 §9.2 |

### C.4 预设模版参数完整清单

每个 `presetTemplate` 对应的完整参数可从 [PresetRegistry.java](../ai-rag-service-java/ai-rag-service/src/main/java/com/airag/domain/preset/PresetRegistry.java) 中查阅，关键字段包括：

| 参数 | 类型 | 说明 |
|---|---|---|
| `chunkSize` | Integer | 分块最大字符数 |
| `chunkOverlap` | Integer | 分块重叠字符数 |
| `chunkStrategy` | String | 分块策略: `general` / `title` / `paragraph` / `faq` / `table_first` |
| `cleanLevel` | String | 清洗级别: `light` / `standard` / `strict` |
| `removeHeadersFooters` | Boolean | 移除页眉页脚 |
| `removeTocNoise` | Boolean | 移除目录噪声 |
| `fixBrokenLines` | Boolean | 修复断行 |
| `unifyFullwidthChars` | Boolean | 统一全角半角 |
| `removeDuplicateParagraphs` | Boolean | 去重段落 |
| `normalizeListMarkers` | Boolean | 标准化列表标记 |
| `removeSpecialSymbols` | Boolean | 移除特殊符号 |
| `titlePriorityEnabled` | Boolean | 启用标题权重 |
| `searchMode` | String | 检索模式: `hybrid` / `vector` / `keyword` / `title_tag` |
| `vectorTopK` / `bm25TopK` / `titleTopK` / `entityTopK` / `tagTopK` | Integer | 多路召回候选数（五路：向量、BM25关键词、标题/标签、GraphRAG实体锚定、标签通道） |
| `vectorWeight` / `bm25Weight` / `titleWeight` / `entityWeight` / `tagWeight` | Double | 多路融合权重（五路：向量 0.45、BM25 0.30、标题 0.15、实体 0.05、标签 0.05） |
| `rerankTopN` | Integer | ReRank 保留条数 |
| `scoreThreshold` | Double | 分数阈值 |
| `contextLimit` | Integer | 问答上下文条数 |
| `temperature` | Double | LLM 温度 |
| `refuseThreshold` | Double | LLM 拒答阈值 |

> 以上参数均可通过 `presetOverrides` 在创建知识对象时覆盖。不传则使用 `presetTemplate` 对应预设值，再下游使用知识库级默认值。
