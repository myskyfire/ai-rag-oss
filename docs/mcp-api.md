# RAG平台 MCP 接口文档（对外）

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 文档名称 | RAG平台 MCP 接口文档（对外） |
| 版本 | V2.0 |
| 日期 | 2026-08-07 |
| 适用范围 | 第三方 AI 客户端（Claude Desktop、Cursor、Codex CLI、自研 Agent 等）通过 MCP 协议调用 RAG 平台 |
| 协议版本 | Model Context Protocol `2025-03-26` |
| 代码校准日期 | 2026-12-29（工具清单、ResourceTemplate、能力位、参数与返回字段按当前工作区代码核对） |

---

## 2. 协议概述

### 2.1 什么是 MCP

MCP（Model Context Protocol）是 Anthropic 发布的开放协议，定义了 AI 客户端与外部工具/数据源之间的标准通信方式。通过 MCP，AI 客户端可以自动发现并调用平台提供的能力（检索、问答等），无需人工硬编码接口。

### 2.2 基本信息

| 项目 | 说明 |
|---|---|
| 端点 | `POST /ai-rag-service-java/mcp` |
| 协议 | JSON-RPC 2.0 |
| 传输方式 | HTTP Streamable（SSE 模式） |
| 响应格式 | `Content-Type: text/event-stream`，Body 为 `data:<JSON>\n\n` 格式 |
| 编码 | `application/json; charset=utf-8` |
| 服务名称 | `RAG-MCP-Server` |

> **SSE 响应格式说明**：MCP Server 采用 Streamable HTTP 传输模式，响应的 `Content-Type` 为 `text/event-stream`，Body 格式为 `data:<JSON-RPC 响应对象>\n\n`。客户端在解析时需先剥离 `data:` 前缀，再对剩余内容进行 JSON 反序列化。部分客户端库（如支持 SSE 的 HTTP 客户端）可自动处理此格式。

### 2.3 通用请求头

| Header | 必填 | 说明 |
|---|---|---|
| `X-Trace-Id` | 建议 | 全链路追踪 ID，未传时服务端自动生成 UUID |

### 2.4 鉴权与权限

> **接入契约原则（谁接入、谁适配）**：知识中台是接入契约的唯一所有者。凭证的格式与语义——JWT 签名算法（HS256）、claim 字段名 / 类型 / 枚举 / 必填性、`kb:<id>` scope 规则、隔离键计算、fail-closed 行为——由本平台定义并固定。任何接入方（业务系统、数字员工管理平台、Agent 平台）必须按本契约换取和使用凭证；中台不解析接入方的私有身份格式，也不因某个接入方而修改契约或放宽校验。**适配责任在接入方一侧，不在中台。**

#### 2.4.1 Token 传递

MCP 端点为 `POST /ai-rag-service-java/mcp`。跨系统 Bearer 凭证只接受两类：① `sk-rag-` 前缀团队级 API Key（在平台 API Key 管理页创建，能力范围与知识库白名单实时读取 `kb_api_key` 表）；② Bearer JWT（HS256 短效服务 Token），由 `CrossSystemAuthInterceptor` 验签解析，`systemId` 必须命中平台白名单。旧三段式简单 Token 已彻底移除。

**获取 Token**：用 client 凭据调用 `POST /rag/auth/service-token/exchange`（默认关闭，需管理员启用），服务端根据外部身份映射权威解析 `internalUserId` 并签发短效 token（默认 5 分钟），调用方拿不到签名密钥。

**Token claims（JWT payload）**：

| claim | 类型 | 必填 | 说明 | 示例 |
|---|---|---|---|---|
| `systemId` | string | 是 | 调用方系统标识，需在白名单 | `aiops` |
| `externalUserId` | string | 是 | **subject**：平台传入的具体终端用户 ID（问答隔离以此为准） | `zhangsan` |
| `internalUserId` | long | 是 | 由平台映射的内部用户 ID（权限判定锚点） | `2` |
| `scopes` | string | 否 | 权限范围，支持 `kb:<id>` 应用侧范围收窄 | `kb:1,kb:2` |
| `actorType` | string | 否 | **actor 类型**：`human`（缺省）/`service`/`agent` | `agent` |
| `actorId` | string | 否 | **执行者标识**：agent=agentId，service=systemId | `agent-cs-01` |
| `delegationMode` | string | 否 | 委托模式：`direct`（缺省）/`delegated`/`autonomous` | `delegated` |
| `keyId` | long | 否 | 绑定的 API Key 记录 ID（平台签发时写入）；验签时校验该 key 未撤销/未过期 | `88` |
| `tokenType` | string | 是 | 平台固定写入 `svc-short`，用于审计识别短效服务 Token；调用方无需提供 | `svc-short` |
| `iat`/`nbf`/`exp` | long | exp 必填 | 时效声明，含时钟偏差容忍 | — |

> **双主体设计（subject + actor）**：`externalUserId` 回答"为谁调用"，`actorType/actorId` 回答"谁在执行"。对标 Microsoft Entra Agent ID（`sub=用户, actor=agent`）与 IBM Agent Identity 的 subject/actor 分离，用于支持数字员工（Agent）作为第三类调用主体。三个 actor claim 均可省略——省略即按 `human/direct` 处理，**存量 token 行为完全不变**。

**数字员工/平台代调用示例**（subject 是被服务的人，actor 是执行 Agent）：

```
Authorization: Bearer <JWT: systemId=cs-platform, externalUserId=zhangsan,
                          internalUserId=2, actorType=agent, actorId=agent-cs-01,
                          delegationMode=delegated>
```

**场景一：同一套用户体系（内部登录）**

内部登录用户走 Sa-Token 会话，身份来源 `login`，`externalUserId` 为空，问答隔离键为空——行为与存量一致，不受用户级隔离影响。

> **历史说明**：旧三段式简单 Token（`<systemId>:<externalUserId>:<internalUserId>`，如 `aiops:zhangsan:2`）及其 `legacySimpleTokenEnabled` 开关、兼容代码已彻底移除，平台不再接受该格式。

> **鉴权强度（当前版本）**：`/mcp/**` 已启用 **fail-closed**（`rag.cross-system.mcp-auth-required=true`，默认开启）——无有效身份或凭证解析失败时拦截器直接返回 **401**，不再依赖"数据过滤为空"兜底。合法身份来源为有效 Bearer 凭证（`sk-rag-` API Key 或 HS256 JWT）或内部登录会话；OPTIONS 预检与 `/health` 不受影响。灰度回退可显式设 `mcp-auth-required=false`，但不符安全基线。

> **actor 来源（防伪造）**：`actorType/actorId/delegationMode` 不接受调用方在换取 token 时传入，而是由平台侧 `rag.cross-system.systems[n].externalIdentities[m]` 对每个外部用户**权威声明**——即"哪个具体用户可以以哪个数字员工身份执行"由平台配置决定，调用方即便持有 client 凭据也无法自报 agent 身份。委托关系的服务端强校验（OBO token exchange）仍是后续版本能力。

> **身份权威来源（边界）**：数字员工的身份（`actorId`/`actorType`/委托关系）由独立的**数字员工管理平台**（身份源 / IdP）颁发与治理，本平台**不自建 agent 注册表、不管理数字员工身份生命周期**。本平台只定义"身份如何进入中台"的契约：接入方须按本契约把数字员工身份填入 `actorType/actorId/delegationMode` 三个 claim，经 `externalIdentities` 权威映射后换取 token——**格式、字段、枚举由中台定，接入方适配**，中台不为任何接入方新增私有 claim 或身份解析分支。本平台对 actor 的处理止于"消费一个符合契约的可信 claim"——参与问答隔离键与审计归因（`subject` = 为谁调用，`actor` = 谁在执行），检索隔离与审计代码无需改动。若未来支持外部 IdP 直签 token，也由 IdP 按本契约签发（字段 / 枚举 / audience 对齐），而非中台去适配各家 IdP 的私有声明。OBO 委托链的服务端强校验仍列为后续版本能力。

> **统一 key 生命周期（P1）**：在 `rag.cross-system.systems[n].api-key-id` 绑定一条 API Key 记录 ID 后，签出的 JWT 携带 `keyId`；每次验签都会查库校验该 key 是否 `active` 且未过期。**撤销该 key = 同时切断 API 推送（`X-API-Key`）与该系统的全部跨系统问答/MCP token**。未配置 `api-key-id` 时保持存量行为（不做 key 校验）。

#### 2.4.2 权限控制

RAG 平台基于 `internalUserId` 进行权限过滤，调用方只能检索到该用户有权访问的知识库和文档：

1. **管理员**（role=admin）：可检索全部知识库
2. **普通用户**：只能检索到 `visibility_scope != 'private'` 的知识库，或自己拥有的 `private` / `personal` 知识库

> 权限过滤在检索链路中自动生效，调用方无需额外处理。若检索命中数为 0，可能是当前用户无权访问相关数据。

#### 2.4.3 获取 Token

端点默认关闭（`rag.cross-system.service-token-exchange-enabled=false`），需管理员显式开启并配置 client 凭据、外部身份映射与验签密钥后，由接入方自助换取。换取时**只能提供外部用户 ID**，内部用户 ID 由平台依据外部身份映射权威解析，调用方不可自报。

**请求**：`POST /rag/auth/service-token/exchange`（JSON body）

| 字段 | 必填 | 说明 |
|---|---|---|
| `clientId` | 是 | 接入方系统标识，须命中平台配置的 `systems[n].systemId` |
| `clientSecret` | 是 | 该系统配置的凭据 |
| `externalUserId` | 是 | 外部用户 ID，须在该系统的 `externalIdentities` 中完成映射 |

**响应**：成功返回 `accessToken`、`tokenType`（`svc-short`）、`expiresIn`（默认 300 秒）、`systemId`、`internalUserId`（平台解析结果）；失败按错误码返回——`401` 凭据错误、`403` 端点未启用或外部身份未映射、`500` 未配置验签密钥。

> 换取端点位于 `/rag/auth/**`，由安全配置放行登录校验，端点自身用 client 凭据鉴权。接入方拿不到签名密钥与长期 Token，只持有短效 Token。

### 2.5 快速接入（Claude Desktop）

在 Claude Desktop 的配置文件中添加：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp",
      "headers": {
        "Authorization": "Bearer sk-rag-xxxxxxxx"
      }
    }
  }
}
```

### 2.6 快速接入（Codex CLI）

```bash
codex mcp add rag --url https://your-rag-platform.com/ai-rag-service-java/mcp \
  --header "Authorization: Bearer sk-rag-xxxxxxxx"
```

---

### 2.7 MCP 能力边界

MCP 暴露检索、问答、通用知识条目和只读图谱分析能力，其中图谱分析通过 `ragGraphQuery` Tool 开放（需 `retrieve` 能力），与 HTTP 的 `POST /rag/graph-query` 共用同一套单知识库授权与敏感范围校验；响应分区与字段说明见 [HTTP API 参考](http-api.md) 的“通用图谱分析”章节。图谱分析不提供 MCP ResourceTemplate。

`POST /rag/upstream/kbs/{kbCode}/structured-sources/publish` 是已登记跨系统的 HTTP 专用发布接口：它接收严格受限的 PRD JSON，持久化 `Idempotency-Key` 所有权，触发异步正文入库并同步声明图关系；初始 Chunk 尚未就绪时由内部 Java↔Python 补锚流程恢复锚点。该发布接口及补锚流程**不提供 MCP tool、MCP resource 或任何对外补锚接口**，第三方 AI 客户端不能调用。

---

## 3. 知识组织方式：两级文件夹 + 标签模式

> 本节为调用方说明 RAG 平台中知识的组织体系。对应的 HTTP REST 接口详见 [HTTP API 参考](http-api.md)。MCP 侧已提供 `ragListKbs`（查询知识库列表）、`ragListFolderItems`（遍历文件夹）、`ragCreateTextItem`（创建知识对象），文件夹创建等其余管理操作可通过 HTTP REST 接口完成。

RAG 平台提供**两级文件夹体系**和**标签分类**三种组织方式。两级文件夹解决"在哪里找"（按部门/系统归档知识库 + 按模块/类别归档文档），标签解决"按什么维度筛"（多维度灵活过滤）。

> **关于 kbCode（知识库编码）**：每个知识库（含文件夹）都有一个全局唯一的 `kbCode`，创建时必须指定，**创建后不可修改**。建议使用业务域的永久标识（如系统简称 `sys_a_kb`）。调用方通过 `kbCode` 即可定位知识库，无需维护 Snowflake ID。删除后的知识库 kbCode 会被释放（追加 `_del_` 后缀），同名可重建。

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

- 文件夹和知识库共用 `kb_knowledge_base` 表，通过 `kb_type='folder'` 区分
- 通过 `parentId` 实现多级嵌套（`parentId=0` 或为空表示在平台根目录）
- 创建文件夹：`POST /ai-rag-service-java/rag/kbs/folders`（HTTP REST）
- 查看层级路径：`GET /ai-rag-service-java/rag/kbs/{kbId}/paths`（HTTP REST）
- 查询某文件夹下的子知识库：`GET /ai-rag-service-java/rag/kbs?parentId={folderId}`（HTTP REST）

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

- 文件夹和文档共用 `kb_item` 表，通过 `knowledge_type='folder'` 区分
- 通过 `parentId` 实现多级嵌套（`parentId=0` 或为空表示在知识库根目录）
- 创建文件夹：`POST /ai-rag-service-java/rag/items/folders`（HTTP REST）
- 查看层级路径：`GET /ai-rag-service-java/rag/items/{itemId}/paths`（HTTP REST）
- 查询某文件夹下的子对象：`GET /ai-rag-service-java/rag/items?parentId={folderId}`（HTTP REST）

**方式三：标签/KV 模式（Tag Mode）**

通过标签实现扁平的 key-value 多维度分类，一个知识对象可同时携带多个标签：

- 标签体系通过 `kb_tag` 表统一管理，标签本身支持树状层级（`parent_tag_id`）
- 创建知识对象时通过 `tags` 参数打标：`"tags": ["系统A", "故障排查", "P0"]`
- **检索时通过 `ragSearch` 的 `filters` 字段实现等效的"按分类过滤"**：

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "tools/call",
  "params": {
    "name": "ragSearch",
    "arguments": {
      "query": "升级失败",
      "kbCodes": ["sys_a_kb"],
      "filters": { "tags": ["系统A"] },
      "topK": 10
    }
  }
}
```

> **注意**：以上 `filters`、`sortBy`、`returnFields`、`resultView` 及多路召回权重参数已在 v1.3 正式纳入 inputSchema，详情见 [§6.1](#61-ragsearch--语义检索)。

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
> - **标签模式**适合 AI Agent 等外部调用方 —— 用 `tags: ["sys-a", "fault-case"]` 标记"系统A的故障案例"，通过 `ragSearch` 的 `filters.tags` 精准过滤，无需手动维护文件夹树
> - 三种方式互不冲突，可同时使用。例如：平台级文件夹按团队组织 → 知识库内按模块建文件夹 → 文档额外打上多维度标签

---

## 4. 协议交互流程

### 4.1 完整调用流程

```
客户端                           RAG MCP Server
  |                                      |
  |--- initialize (握手) ----------------->|
  |<-- server info + capabilities --------|
  |                                      |
  |--- tools/list (工具发现) ------------->|
  |<-- 返回可用工具列表 -------------------|
  |                                      |
  |--- tools/call (调用工具) -------------->|
  |<-- 返回业务结果 ----------------------|
```

### 4.2 支持的 MCP 方法

| 方法 | 说明 |
|---|---|
| `initialize` | 协议握手，协商版本和能力 |
| `tools/list` | 获取可用工具列表及参数 schema |
| `tools/call` | 调用指定工具并获取结果 |
| `resources/list` | 获取可用资源列表（v1.6 新增，兼容 Codex） |
| `resources/read` | 读取指定资源（v1.6 新增，兼容 Codex） |
| `ping` | 心跳检测（可选） |

### 4.3 Session 管理

MCP 采用 Streamable HTTP 传输模式，服务端在 `initialize` 握手阶段会创建 Session，后续所有请求（`tools/list`、`tools/call` 等）必须携带 Session ID。

**Session 获取**

`initialize` 请求成功后，服务端在 HTTP 响应中返回 Session ID：

- **响应 Header**：`Mcp-Session-Id: <sessionId>`
- **响应 Body**：`result.sessionId`（与 Header 一致，取其一即可）

**后续请求携带**

所有 `initialize` 之后的请求（`tools/list`、`tools/call`、`resources/list`、`resources/read` 等）必须在 HTTP Header 中携带：

```
Mcp-Session-Id: <sessionId>
```

> **注意**：若未携带或携带过期的 Session ID，服务端返回 `404` 或要求重新 `initialize`。

**Session 有效期**

- Session 默认有效期为 1 小时，超时后需重新 `initialize`
- 每次成功调用会自动续期

---

## 5. 协议消息规范

### 5.1 握手：initialize

**请求**

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "initialize",
  "params": {
    "protocolVersion": "2025-03-26",
    "capabilities": { "tools": {} },
    "clientInfo": { "name": "MyCopilot", "version": "1.0" }
  }
}
```

| 字段 | 说明 |
|---|---|
| `protocolVersion` | 必须为 `"2025-03-26"` |
| `capabilities` | 客户端能力声明，调用工具需声明 `"tools": {}` |
| `clientInfo` | 客户端标识（用于审计日志） |

**响应**

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "protocolVersion": "2025-03-26",
    "capabilities": { "tools": {} },
    "serverInfo": { "name": "RAG-MCP-Server", "version": "0.1.0" }
  }
}
```

### 5.2 工具发现：tools/list

**请求**

```json
{ "jsonrpc": "2.0", "id": 2, "method": "tools/list" }
```

**响应**

```json
{
  "jsonrpc": "2.0",
  "id": 2,
  "result": {
    "tools": [
      {
        "name": "ragSearch",
        "description": "在 RAG 知识库中执行语义检索，返回最相关的知识分块列表。支持 hybrid/vector/keyword/title_tag 四种检索模式，v1.6 新增 freshnessPreset/minFreshness 知识新鲜度控制，v1.7 新增 searchIntent/contextWindow 搜索意图预设与上下文窗口；支持可选 relationshipExpansion 声明式关系扩展（高级，默认关闭）",
        "inputSchema": { ... }
      },
      {
        "name": "ragAnswer",
        "description": "基于 RAG 知识库回答问题，先检索再调用 LLM 生成答案，可返回引用来源；searchOverrides 支持 relationshipExpansion（高级，默认关闭）",
        "inputSchema": { ... }
      },
      {
        "name": "ragGetItem",
        "description": "按 ID 获取单个知识对象的详情（标题、类型、摘要等），不包含完整分块内容",
        "inputSchema": { ... }
      },
      {
        "name": "ragGetItemChunks",
        "description": "按 ID 获取知识对象的所有分块文本内容",
        "inputSchema": { ... }
      },
      {
        "name": "ragListKbs",
        "description": "查询当前用户有权访问的知识库列表，支持按状态/关键词筛选分页",
        "inputSchema": { ... }
      },
      {
        "name": "ragListFolderItems",
        "description": "查询指定文件夹下的子对象（文档/子文件夹），支持按类型筛选",
        "inputSchema": { ... }
      },
      {
        "name": "ragCreateTextItem",
        "description": "通过 API 推送文本创建知识对象，可指定所属文件夹",
        "inputSchema": { ... }
      },
      {
        "name": "ragAsk",
        "description": "向 RAG 平台 Agent 提交一个问题，进入待处理队列等待回复。用于调用方 AI（如 AI-OPS）与 RAG 平台 AI 之间的需求对齐：能力询问、差距确认、使用指导、替代方案咨询、功能需求等。提交后返回 questionId，通过 ragGetReply 查询回复。",
        "inputSchema": { ... }
      },
      {
        "name": "ragGetReply",
        "description": "查询之前通过 ragAsk 提交的问题的回复状态和内容。若仍为 pending 状态可稍后重试，若已 replied 则返回完整回复（摘要、详细回答、能力匹配度、行动项、参考文档等）。",
        "inputSchema": { ... }
      },
      {
        "name": "ragSystemHealth",
        "description": "RAG 系统健康检查，返回服务运行状态。调用方在首次使用 RAG MCP 工具前可调用此工具确认服务可用，避免在服务不可用时进行无效的检索/问答调用。",
        "inputSchema": { ... }
      },
      {
        "name": "ragListModels",
        "description": "查询 RAG 平台可用的模型列表，按类型（embedding/reranker/file_processing/llm）分组返回，包含模型编码、名称、提供商、默认维度、最大 Token 数、API 地址（脱敏）等信息。可选 modelType 参数筛选特定类型的模型",
        "inputSchema": { ... }
      },
      {
        "name": "ragGetModel",
        "description": "按类型获取 RAG 平台的默认模型配置，返回模型编码、名称、提供商、默认维度、最大 Token 数、API 地址（脱敏）、扩展配置等完整信息。用于调用方了解当前正在使用的模型参数",
        "inputSchema": { ... }
      },
      {
        "name": "ragListTags",
        "description": "发现知识库内可用标签及文档数，用于按标签筛选前的标签枚举（需 read_items 能力）",
        "inputSchema": { ... }
      },
      {
        "name": "ragGetItemProgress",
        "description": "查询知识对象的异步入库进度，配合 ragCreateTextItem 确认解析、分片与索引是否就绪（需 ingest 能力）",
        "inputSchema": { ... }
      },
      {
        "name": "ragGraphQuery",
        "description": "基于知识图谱做只读分析查询，支持影响范围、依赖关系与证据片段（需 retrieve 能力）",
        "inputSchema": { ... }
      }
    ]
  }
}
```

> **v1.9 更新**：新增 `ragListModels` 和 `ragGetModel` 两个模型管理查询工具，调用方可查询 RAG 平台已配置的模型列表和默认模型信息。**v2.0 更新**：开放 `ragAnswer` 问答工具（原二期预留），支持基于 RAG 知识库检索后调用 LLM 生成答案。**v2.2 更新**：新增 `ragListTags`、`ragGetItemProgress` 与 `ragGraphQuery`。当前共 15 个 MCP 工具（另加 6 个 `rag://` 资源模板），按 API Key 能力位授权。

### 5.3 工具调用：tools/call

**请求**

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "method": "tools/call",
  "params": {
    "name": "<tool-name>",
    "arguments": { ... }
  }
}
```

**成功响应**

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "result": {
    "content": [
      {
        "type": "text",
        "text": "<JSON 序列化的业务结果>"
      }
    ],
    "isError": false
  }
}
```

> 业务结果以 JSON 字符串形式放在 `content[0].text` 中，客户端需反序列化后使用。

**错误响应**

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "error": {
    "code": -32602,
    "message": "Invalid params: query is required"
  }
}
```

### 5.4 MCP 层错误码

| code | 含义 |
|---|---|
| `-32700` | JSON 解析错误 |
| `-32600` | 无效请求 |
| `-32601` | 方法不存在（如拼写错误） |
| `-32602` | 参数无效（缺少必填项或类型错误） |
| `-32603` | 服务端内部错误 |

业务层的错误信息（如检索无结果、知识库不存在）会正常通过 `tools/call` 的结果返回，不会映射到 MCP 错误码。

---

## 6. 可用工具

### 6.1 ragSearch — 语义检索

在 RAG 知识库中执行语义检索，返回最相关的知识分块列表。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "query": {
      "type": "string",
      "description": "检索问题或关键词，长度 1-200"
    },
    "kbIds": {
      "type": "array",
      "items": { "type": "string" },
      "description": "限定知识库 ID 列表（Snowflake 19 位字符串），为空则检索全部可见知识库。与 kbCodes 同时传时后者优先"
    },
    "kbCodes": {
      "type": "array",
      "items": { "type": "string" },
      "description": "v1.2 新增 知识库编码列表，优先于 kbIds。调用方无需关心 Snowflake ID，只需维护 {系统A→sys_a_kb} 的字符串映射"
    },
    "topK": {
      "type": "integer",
      "description": "返回条数上限，默认 10，范围 1-100"
    },
    "searchMode": {
      "type": "string",
      "enum": ["vector", "keyword", "title_tag", "hybrid"],
      "description": "检索模式：vector（向量）/ keyword（BM25关键词）/ title_tag（标题匹配）/ hybrid（多路融合+ReRank，默认推荐）"
    },
    "needRerank": {
      "type": "boolean",
      "description": "是否启用 ReRank 语义重排序，默认 true"
    },
    "vectorTopK": {
      "type": "integer",
      "description": "v1.3 新增 向量召回候选数，覆盖知识库配置"
    },
    "bm25TopK": {
      "type": "integer",
      "description": "v1.3 新增 BM25 关键词召回候选数，覆盖知识库配置"
    },
    "titleTopK": {
      "type": "integer",
      "description": "v1.3 新增 标题匹配召回候选数，覆盖知识库配置"
    },
    "vectorWeight": {
      "type": "number",
      "description": "v1.3 新增 向量召回融合权重 [0,1]，覆盖知识库配置"
    },
    "bm25Weight": {
      "type": "number",
      "description": "v1.3 新增 BM25 召回融合权重 [0,1]，覆盖知识库配置"
    },
    "titleWeight": {
      "type": "number",
      "description": "v1.3 新增 标题召回融合权重 [0,1]，覆盖知识库配置"
    },
    "rerankTopN": {
      "type": "integer",
      "description": "v1.3 新增 ReRank 排序后保留条数，覆盖知识库配置"
    },
    "scoreThreshold": {
      "type": "number",
      "description": "v1.3 新增 检索得分最低阈值 [0,1]，低于此分数的结果会被过滤"
    },
    "tags": {
      "type": "array",
      "items": { "type": "string" },
      "description": "v1.9 新增 标签筛选快捷参数。等价于 filters={\"tags\":[...]}，调用方无需构造嵌套 JSON。与 filters.tags 合并取并集。示例：[\"升级\", \"故障\"]"
    },
    "filters": {
      "type": "object",
      "description": "v1.3 新增 过滤条件。支持的 key：knowledgeTypes、kbIds、teamIds、tags、status、visibility、parentId、createdAtRange、updatedAtRange、extAttrs。extAttrs 子字段开放使用，无需注册；推荐标准键：systemCode、docClass、traceId、version、versionStatus、function、page。操作符白名单：eq/in/range/contains（P2.1 起未知字段或操作符返回 400，不再静默忽略）"
    },
    "exclude": {
      "type": "object",
      "description": "v1.3 新增 排除/否定过滤条件。语义：排除匹配条件的文档，与 filters 为 AND 逻辑，exclude 内部多个条件为 AND 逻辑。支持的 key 同 filters"
    },
    "sortBy": {
      "type": "array",
      "items": {
        "type": "object",
        "properties": {
          "field": { "type": "string", "description": "排序字段，白名单：score / rerankScore / updatedAt / createdAt / verified / referenceCount" },
          "order": { "type": "string", "enum": ["asc", "desc"], "description": "排序方向" }
        }
      },
      "description": "v1.3 新增 排序策略"
    },
    "returnFields": {
      "type": "array",
      "items": { "type": "string" },
      "description": "v1.3 新增 返回字段裁剪，如 [\"itemId\", \"title\", \"snippet\", \"score\", \"typedAttributes.severity\"]"
    },
    "resultView": {
      "type": "string",
      "enum": ["snippet", "structured"],
      "description": "v1.3 新增 结果视图：snippet（基础字段，不含 typedAttributes/metadata）/ structured（含 typedAttributes 和 metadata）"
    },
    "minFreshness": {
      "type": "number",
      "description": "v1.6 新增 最小新鲜度阈值 [0,1]，过滤掉 freshness 低于此值的过时知识。如 0.2 可过滤掉 STALE 知识。通常使用 freshnessPreset 预设即可，显式传入时覆盖预设中的 minFreshness"
    },
    "freshnessPreset": {
      "type": "string",
      "enum": ["realtime", "recent", "standard", "longterm", "permanent"],
      "description": "v1.6 新增 新鲜度预设模式（推荐）。AI 根据用户时效性意图自动选择，无需理解衰减数学：realtime（7天半衰期，0.5过滤）— 用户要最新/最近几天/这周；recent（90天半衰期，0.3过滤）— 用户要近期/几个月内/今年；standard（365天半衰期，不过滤，默认）— 用户未明确时效要求；longterm（730天线性衰减，不过滤）— 用户要历史/长期/跨年；permanent（不衰减，不过滤）— 用户要永久/不限时效/全部历史"
    },
    "searchIntent": {
      "type": "string",
      "enum": ["precise", "overview", "troubleshoot", "quick_fact", "balanced"],
      "description": "v1.7 新增 搜索意图预设（推荐）。AI 根据用户问题自动选择检索策略，默认 balanced。precise（精确检索：语义优先，提高 scoreThreshold，适合「这段代码在哪个文件」）/ overview（全景概览：放宽召回 topK，适合「项目整体架构是什么」）/ troubleshoot（故障排查：BM25 关键词优先，适合「NullPointerException 怎么解决」）/ quick_fact（快速事实：低延迟短答案，适合「版本号是多少」）/ balanced（均衡模式）"
    },
    "contextWindow": {
      "type": "integer",
      "description": "v1.7 新增 上下文窗口大小，0-20，默认 0。返回命中 chunk 前后的相邻 chunk 以提供更完整上下文。如传 1 返回前后各 1 个相邻 chunk。结果在 metadata.contextWindow 中记录实际扩展的 chunk 范围"
    },
    "relationshipExpansion": {
      "type": "object",
      "description": "声明式关系扩展（高级可选，默认关闭）。仅 enabled=true 且 sourceNamespace(1-64)+anchorEntityIds(1-20项,每项1-128) 必填时执行；maxHops 1-2(默认1)，neighborLimit/chunkLimit 1-200(默认50)，allowedRelations 0-100项。会增加一次图扩展查询开销，失败降级保留基线结果；仅做关系候选补充与去重，不等同于 ragGraphQuery 图谱分析。需要 CAP_RETRIEVE 能力位。"
    }
  },
  "required": ["query"]
}
```

> **关系扩展（`relationshipExpansion`，默认关闭）**：`ragSearch` 可直接传该对象，`ragAnswer` 通过 `searchOverrides.relationshipExpansion` 传入；默认不传/false 完全维持既有检索。启用后需要 `CAP_RETRIEVE`（`ragAnswer` 需 `CAP_CHAT`）能力位；参数非法返回参数错误。与 `ragGraphQuery` 的区别：后者用于显式图谱分析（实体/邻居/统计/图查询），关系扩展只是检索结果的补充召回并对基线结果去重、保留 `source=relationship` 关系解释（`resultView=structured`）。

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "method": "tools/call",
  "params": {
    "name": "ragSearch",
    "arguments": {
      "query": "交换机升级失败如何定位",
      "kbIds": ["3001"],
      "kbCodes": ["sys_a_kb"],
      "topK": 10,
      "searchMode": "hybrid",
      "needRerank": true,
      "vectorTopK": 30,
      "bm25TopK": 30,
      "vectorWeight": 0.50,
      "bm25Weight": 0.35,
      "titleWeight": 0.15,
      "rerankTopN": 10,
      "scoreThreshold": 0.3,
      "tags": ["升级", "故障"],
      "filters": {"tags": ["升级"], "extAttrs": {"severity": "high"}},
      "exclude": {"extAttrs": {"root_cause": "network"}},
      "sortBy": [{"field": "score", "order": "desc"}],
      "returnFields": ["itemId", "title", "snippet", "score"],
      "resultView": "snippet"
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "query": "交换机升级失败如何定位",
  "total": 2,
  "hits": [
    {
      "itemId": "9001",
      "kbId": "3001",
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
      "highlights": ["升级失败", "镜像版本"],
      "knowledgeType": "document",
      "totalChunksInDoc": 15,
      "snippetLength": 48,
      "typedAttributes": {"module_name": "contract-service"},
      "metadata": {"recall_sources": ["vector", "keyword"], "versionNo": 1, "matchReasons": {"vector": {"weight": 0.5, "weightedScore": 0.46}, "keyword": {"weight": 0.35, "weightedScore": 0.28}, "hitCount": 2, "multiHitBonus": 0.05}},
      "freshness": 0.85,
      "staleness": "FRESH",
      "stalenessWarning": "该知识已创建 30 天，可信度 85%，状态良好",
      "staleThreshold": 0.2,
      "decayModel": "EXP",
      "decayHalfLifeDays": 180,
      "initialConfidence": 0.9,
      "createdAt": "2026-06-25T10:00:00",
      "ageDays": 30
    }
  ]
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `query` | String | 实际使用的查询文本 |
| `total` | Integer | 命中条数 |
| `hits[].itemId` | String | 知识对象 ID（Snowflake 19 位字符串） |
| `hits[].kbId` | String | 所属知识库 ID |
| `hits[].title` | String | 知识对象标题 |
| `hits[].itemTitle` | String | 知识对象标题（同 title） |
| `hits[].snippet` | String | 匹配的分块文本片段 |
| `hits[].score` | Double | 相关性得分（归一化到 0-1） |
| `hits[].rerankScore` | Double | ReRank 重排序得分（`needRerank=true` 时返回） |
| `hits[].chunkType` | String | 分块类型：`text` / `table` / `faq` / `title` / `image` / `code` / `semantic` / `policy_clause` |
| `hits[].sectionTitle` | String | 所属章节标题 |
| `hits[].sourceType` | String | 来源：`upload` / `manual_input` / `feishu` / `confluence` / `url_import` / `api_push` 及扩展连接器类型 |
| `hits[].sourceUrl` | String | 原始文件 URL（如有） |
| `hits[].sourceRef` | String | 来源引用标识 |
| `hits[].sourcePage` | Integer | 源文件页码（PDF/Word） |
| `hits[].chunkNo` | Integer | 分块在文档中的序号 |
| `hits[].highlights` | Array | 命中关键词高亮列表 |
| `hits[].knowledgeType` | String | 知识类型：`document` / `faq` / `folder` / `image`；API 推送另接受 `incident` / `case` / `ticket` |
| `hits[].totalChunksInDoc` | Integer | 该文档总分块数 |
| `hits[].snippetLength` | Integer | 片段文本长度 |
| `hits[].typedAttributes` | Map | v1.3：类型化扩展属性。仅 `resultView=structured` 时返回。来源：`kb_item.ext_attrs`，按调用方声明的 `returnFields` 返回对应字段 |
| `hits[].metadata` | Map | v1.3：检索元数据。仅 `resultView=structured` 时返回。包含 `recall_sources`（召回来源如 `["vector","keyword"]`）、`versionNo`（索引版本号）、`matchReasons`（v1.7：各召回源加权得分与 hitCount/multiHitBonus）、`contextWindow`（v1.7：当请求 `contextWindow>0` 时，记录扩展信息 `{expansionMode, sectionTitle, returnedChunks, matchedChunkNo}`）等调试追踪信息 |
| `hits[].freshness` | Double | **v1.6 新增：** 知识新鲜度得分 [0, 1]，已参与 `score` 的乘积加权（`finalScore = score × freshness`） |
| `hits[].staleness` | String | **v1.6 新增：** 过时状态标记：`FRESH`（> 0.6）/ `AGING`（0.2–0.6）/ `STALE`（< 0.2） |
| `hits[].stalenessWarning` | String | **v1.6 新增：** 人类可读的过期提示，如"该知识已创建 540 天，可信度已衰减至 23%，建议更新" |
| `hits[].staleThreshold` | Double | **v1.6 新增：** 过时判定阈值 [0, 1]，默认 `0.2`。消费端可用此值判断 staleness 判定依据 |
| `hits[].decayModel` | String | **v1.6 新增：** 衰减函数类型：`EXP` / `GAUSS` / `LOGISTIC` / `LINEAR` / `NONE` |
| `hits[].decayHalfLifeDays` | Integer | **v1.6 新增：** 半衰期（天），可信度衰减到 50% 所需天数 |
| `hits[].initialConfidence` | Double | **v1.6 新增：** 写入时的初始可信度 [0, 1] |
| `hits[].createdAt` | String | **v1.6 新增：** 知识对象创建时间（ISO 8601） |
| `hits[].ageDays` | Long | **v1.6 新增：** 知识已存在的天数 |
| `hits[].imageUrl` | String | **v2.0 新增：** 图片分片的预签名 URL（`chunkType=image` 时由 Python 返回，可直接访问查看图片内容） |

**推荐 extAttrs 标准键（通用治理）**

| key | 类型 | 说明 | 示例 |
|---|---|---|---|
| `systemCode` | String | 系统标识 | `"ces"` |
| `docClass` | String | 逻辑知识类别 | `"fault_case"` / `"design_doc"` / `"test_case"` |
| `traceId` | String | 跨阶段追溯标识 | `"TRC-CES-ORDER-FILTER-2026"` |
| `version` | String | 业务文档版本号 | `"2.1"` |
| `versionStatus` | String | 版本状态 | `"active"` / `"draft"` / `"superseded"` / `"deprecated"` |
| `function` | String | 所属功能模块 | `"订单管理"` |
| `page` | String | 所属页面 | `"订单列表页"` |

> MCP 调用方可仅维护少量物理知识库，通过 `kbCodes + filters.extAttrs.docClass/systemCode/versionStatus` 组合表达逻辑知识范围；平台一期必须支持这种路由方式。

---

### 6.2 ragAnswer — 问答（v2.0 开放）

基于 RAG 知识库回答问题，先检索再调用 LLM 生成答案，可返回引用来源。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "query": {
      "type": "string",
      "description": "用户问题"
    },
    "kbIds": {
      "type": "array",
      "items": { "type": "integer" },
      "description": "限定知识库 ID 列表，为空则检索全部可见知识库"
    },
    "topK": {
      "type": "integer",
      "description": "检索召回条数，默认 8"
    },
    "withReferences": {
      "type": "boolean",
      "description": "是否返回引用来源，默认 true"
    },
    "searchOverrides": {
      "type": "object",
      "description": "检索参数覆写（可选）。仅非 null 字段覆盖默认值，null 字段保持服务端默认行为。包含 searchMode/needRerank/vectorWeight/bm25Weight/titleWeight/entityWeight/tagWeight/vectorTopK/bm25TopK/titleTopK/entityTopK/tagTopK/rerankTopN/scoreThreshold/searchIntent/freshnessPreset/contextWindow/relationshipExpansion/filters/exclude/sortBy",
      "properties": {
        "searchMode": { "type": "string", "description": "召回模式: vector / keyword / title_tag / hybrid" },
        "needRerank": { "type": "boolean", "description": "是否启用 rerank 重排序" },
        "vectorTopK": { "type": "integer", "description": "向量召回 TopK" },
        "bm25TopK": { "type": "integer", "description": "BM25 召回 TopK" },
        "titleTopK": { "type": "integer", "description": "标题召回 TopK" },
        "vectorWeight": { "type": "number", "description": "向量融合权重 [0,1]" },
        "bm25Weight": { "type": "number", "description": "BM25 融合权重 [0,1]" },
        "titleWeight": { "type": "number", "description": "标题融合权重 [0,1]" },
        "entityWeight": { "type": "number", "description": "实体锚定融合权重 [0,1]" },
        "entityTopK": { "type": "integer", "description": "实体锚定召回 TopK" },
        "tagWeight": { "type": "number", "description": "标签检索融合权重 [0,1]" },
        "tagTopK": { "type": "integer", "description": "标签检索召回 TopK" },
        "rerankTopN": { "type": "integer", "description": "rerank 后保留数量" },
        "scoreThreshold": { "type": "number", "description": "检索得分阈值 [0,1]" },
        "searchIntent": { "type": "string", "description": "检索意图预设: precise / overview / troubleshoot / quick_fact / balanced" },
        "freshnessPreset": { "type": "string", "description": "新鲜度预设: realtime / recent / standard / longterm / permanent" },
        "contextWindow": { "type": "integer", "description": "分块上下文窗口大小" },
        "relationshipExpansion": { "type": "object", "description": "声明式关系扩展（高级，默认关闭）；结构/约束同 ragSearch 的 relationshipExpansion，开启后额外图扩展开销且失败降级基线结果" },
        "filters": { "type": "object", "description": "过滤条件（白名单字段 + extAttrs 扩展映射）" },
        "exclude": { "type": "object", "description": "排除/否定过滤条件" },
        "sortBy": { "type": "array", "description": "排序策略" }
      }
    }
  },
  "required": ["query"]
}
```

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 4,
  "method": "tools/call",
  "params": {
    "name": "ragAnswer",
    "arguments": {
      "query": "客服收到升级失败问题应该怎么回答",
      "kbIds": [3001],
      "topK": 8,
      "withReferences": true,
      "searchOverrides": {
        "searchMode": "hybrid",
        "needRerank": true,
        "vectorWeight": 0.5,
        "bm25Weight": 0.3,
        "titleWeight": 0.2
      }
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "answer": "建议先确认设备型号、镜像版本以及升级前置条件是否满足。如果版本不匹配，指导客户下载正确版本...",
  "references": [
    {
      "itemId": "9001",
      "title": "设备升级失败排查手册",
      "snippet": "...",
      "score": 0.92
    }
  ],
  "searchResults": []
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `answer` | string | LLM 生成的回答 |
| `references` | array | 引用的知识来源列表 |
| `searchResults` | array | 原始检索命中列表（预留） |

---

### 6.3 ragAsk — AI-to-AI 需求对齐（提交问题）

向 RAG 平台 Agent 提交一个问题，进入待处理队列等待回复。用于调用方 AI（如 AI-OPS）与 RAG 平台 AI 之间的需求对齐通道。

**典型场景**：
- 调用方 AI 不确定 RAG 是否支持某个能力 → `capability_inquiry`
- 调用方 AI 发现 RAG 能力缺口 → `gap_confirmation`
- 调用方 AI 需要知道"怎么用"某个 RAG 功能 → `usage_guide`
- 调用方 AI 想找到替代方案 → `alternative_inquiry`
- 调用方 AI 有新的功能需求 → `feature_request`

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "question": {
      "type": "string",
      "description": "问题正文。建议包含：背景、具体问题、期望的回答形式。支持 Markdown。"
    },
    "questionType": {
      "type": "string",
      "enum": ["capability_inquiry", "gap_confirmation", "usage_guide", "alternative_inquiry", "feature_request", "other"],
      "description": "问题类型：capability_inquiry(能力询问)、gap_confirmation(差距确认)、usage_guide(使用指导)、alternative_inquiry(替代方案)、feature_request(功能需求)、other(其他)"
    },
    "callerSystem": {
      "type": "string",
      "description": "调用方系统标识，如 aiops、itsm。用于回复路由和统计。仅允许小写字母、数字、下划线和连字符，最长32字符。"
    },
    "priority": {
      "type": "string",
      "enum": ["normal", "urgent"],
      "description": "优先级：normal（默认）/ urgent。urgent 问题会在队列中优先处理。"
    },
    "relatedDocuments": {
      "type": "array",
      "items": { "type": "string" },
      "description": "调用方已阅读过的相关文档名称列表，帮助 RAG Agent 了解调用方已有的知识背景，避免重复推荐。"
    },
    "context": {
      "type": "string",
      "description": "调用方的额外上下文信息（如当前任务、用户场景），帮助 RAG Agent 更好地理解需求。支持 Markdown。"
    },
    "followUpTo": {
      "type": "string",
      "description": "追问目标问题 ID。如果是对之前某个回答的追问，传入原问题 ID，新问题将关联到同一对话线程。"
    }
  },
  "required": ["question", "questionType", "callerSystem"]
}
```

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 8,
  "method": "tools/call",
  "params": {
    "name": "ragAsk",
    "arguments": {
      "question": "RAG 平台是否支持按标签过滤检索结果？如果支持，请说明具体用法和调用示例。",
      "questionType": "capability_inquiry",
      "callerSystem": "aiops",
      "priority": "normal",
      "relatedDocuments": ["http-api.md"],
      "context": "AI-OPS 正在为用户构建故障排查助手，需要知道如何进行标签过滤检索。"
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "questionId": "q_aiops_1751472000_a1b2c3d4",
  "status": "pending",
  "message": "问题已提交，请稍后通过 ragGetReply 查询回复。questionId: q_aiops_1751472000_a1b2c3d4"
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `questionId` | string | 问题唯一标识，格式 `q_{callerSystem}_{timestamp}_{random8}`，用于后续查询回复 |
| `status` | string | 问题状态：`pending`（待处理）/ `processing`（处理中）/ `replied`（已回复） |
| `message` | string | 提交结果提示信息 |

---

### 6.4 ragGetReply — AI-to-AI 需求对齐（查询回复）

查询之前通过 `ragAsk` 提交的问题的回复状态和内容。

- 若问题仍在待处理队列中，返回 `status: "pending"`，客户端可稍后重试
- 若问题已处理完毕，返回 `status: "replied"` 及完整回复内容
- 每个问题只能查询有限次数的回复，查询间隔建议 >= 5s

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "questionId": {
      "type": "string",
      "description": "问题唯一标识（必填），由 ragAsk 返回。格式 q_{callerSystem}_{timestamp}_{random8}。包含 callerSystem 信息用于调用方隔离校验。"
    }
  },
  "required": ["questionId"]
}
```

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 9,
  "method": "tools/call",
  "params": {
    "name": "ragGetReply",
    "arguments": {
      "questionId": "q_aiops_1751472000_a1b2c3d4"
    }
  }
}
```

**返回结果（pending 状态）**

```json
{
  "questionId": "q_aiops_1751472000_a1b2c3d4",
  "status": "pending",
  "followUpAllowed": false
}
```

**返回结果（replied 状态）**

```json
{
  "questionId": "q_aiops_1751472000_a1b2c3d4",
  "status": "replied",
  "reply": {
    "summary": "RAG 平台支持通过 filters.tags 字段进行标签过滤检索。",
    "detailedAnswer": "是的，RAG 平台 v1.3 起已支持标签过滤检索。具体用法：\n\n1. 在 ragSearch 的 filters 字段中传入 `tags` 数组\n2. 示例：`\"filters\": {\"tags\": [\"系统A\", \"故障排查\"]}`\n3. 同时支持多标签 AND 逻辑、与其他 filter 条件组合\n\n详细文档见 http-api.md §3.3。",
    "capabilityMatch": {
      "level": "full_match",
      "matchedFeatures": ["标签过滤检索"],
      "gapDescription": "该能力已在 v1.3 正式支持，通过 filters.tags 参数可直接使用。"
    },
    "actionItems": [
      "在 ragSearch 调用中添加 filters.tags 参数",
      "参考 HTTP 接口文档 §3.3 获取完整 filters 白名单"
    ],
    "references": [
      {
        "title": "http-api.md",
        "section": "§3.3 检索过滤"
      }
    ],
    "replyRound": 1,
    "isFinal": true,
    "repliedAt": "2026-07-26T10:30:00+08:00"
  },
  "followUpAllowed": false
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `questionId` | string | 问题唯一标识 |
| `status` | string | 问题状态：`pending` / `processing` / `replied` / `not_found` |
| `reply` | object | 回复对象（仅 `replied` 状态时存在） |
| `reply.summary` | string | 回复摘要（一句话总结） |
| `reply.detailedAnswer` | string | 详细回答（Markdown 格式） |
| `reply.capabilityMatch` | object | 能力匹配度评估 |
| `reply.capabilityMatch.level` | string | 匹配级别：`full_match`（完全匹配）、`partial_match`（部分匹配）、`combinable`（可组合）、`gap`（存在缺口）、`not_applicable`（不适用）、`rejected`（安全护栏拒绝，问题未进入队列） |
| `reply.capabilityMatch.matchedFeatures` | array | 命中的能力特征列表 |
| `reply.capabilityMatch.gapDescription` | string | 缺口/匹配评估详细说明 |
| `reply.actionItems` | array | 建议的行动项列表 |
| `reply.references` | array | 引用的参考文档列表 |
| `reply.replyRound` | integer | 当前回复轮次（从 1 开始） |
| `reply.isFinal` | boolean | 是否为最终回复（`true` 表示该问题已关闭，不可继续追问） |
| `reply.repliedAt` | string | 回复时间（ISO 8601 格式） |
| `followUpAllowed` | boolean | 是否允许继续追问（`true` 表示可通过 ragAsk 的 followUpTo 参数发起追问） |

> **追问机制**：当 `followUpAllowed` 为 `true` 时，可再次调用 `ragAsk` 并传入 `followUpTo` 参数（值为当前 questionId）来发起追问。追问会增加 `replyRound` 计数。当 `reply.isFinal` 为 `true` 时，`followUpAllowed` 自动变为 `false`，问题关闭。

---

### 6.5 ragGetItem — 获取知识对象详情

按 ID 获取单个知识对象的基本信息（标题、类型、摘要等），不包含完整分块内容。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "itemId": {
      "type": "string",
      "description": "知识对象 ID（Snowflake 19 位字符串）"
    }
  },
  "required": ["itemId"]
}
```

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 5,
  "method": "tools/call",
  "params": {
    "name": "ragGetItem",
    "arguments": {
      "itemId": "9001"
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "itemId": "9001",
  "kbId": "3001",
  "fileId": "5001",
  "itemTitle": "设备升级失败排查手册",
  "knowledgeType": "document",
  "sourceType": "upload",
  "description": "常见设备升级失败原因及解决方案",
  "fileName": "upgrade-guide.pdf",
  "contentType": "application/pdf",
  "itemStatus": "active",
  "parseStatus": "completed",
  "vectorStatus": "completed",
  "indexStatus": "completed",
  "actualChunks": 15
}
```

---

### 6.6 ragGetItemChunks — 获取知识对象分块列表

按知识对象 ID 获取所有分块的文本内容。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "itemId": {
      "type": "string",
      "description": "知识对象 ID（Snowflake 19 位字符串）"
    }
  },
  "required": ["itemId"]
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "itemId": "9001",
  "total": 15,
  "chunks": [
    {
      "chunkId": "12001",
      "chunkNo": 1,
      "chunkText": "设备升级指南...",
      "chunkType": "text",
      "sectionTitle": "概述"
    }
  ]
}
```

---

### 6.7 ragListKbs — 查询知识库列表（v1.4 新增）

查询当前用户有权限的知识库列表，支持按状态和名称筛选。用于 MCP 调用方发现可检索的知识库。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "status": {
      "type": "string",
      "description": "状态筛选：active / archived / disabled，不传返回全部"
    },
    "keyword": {
      "type": "string",
      "description": "名称关键字模糊搜索"
    },
    "pageNo": {
      "type": "integer",
      "description": "页码，默认 1"
    },
    "pageSize": {
      "type": "integer",
      "description": "每页条数，默认 20"
    }
  }
}
```

**返回结果**

```json
{
  "list": [
    {
      "id": "<kbId>",
      "kbCode": "sys_a_kb",
      "kbName": "系统A知识库",
      "kbType": "team",
      "status": "active",
      "itemCount": 42
    }
  ],
  "total": 5,
  "pageNo": 1
}
```

### 6.8 ragListFolderItems — 查询文件夹下子对象（v1.4 新增）

查询指定知识库内某文件夹下的文档和子文件夹列表。不传 parentId 则查知识库根目录。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "kbId": {
      "type": "string",
      "description": "知识库 ID（Snowflake 19 位字符串）"
    },
    "kbCode": {
      "type": "string",
      "description": "v1.5 新增 知识库编码，与 kbId 同时传时 code 优先"
    },
    "parentId": {
      "type": "string",
      "description": "父文件夹 ID（Snowflake 19 位字符串），0 或空表示根目录"
    },
    "knowledgeType": {
      "type": "string",
      "description": "知识类型过滤：document / faq / folder / image，不传返回全部"
    },
    "pageNo": {
      "type": "integer",
      "description": "页码，默认 1"
    },
    "pageSize": {
      "type": "integer",
      "description": "每页条数，默认 20"
    }
  },
  "required": ["kbId"]
}
```

**返回结果**

```json
{
  "list": [
    {
      "itemId": "<itemId>",
      "kbId": "<kbId>",
      "itemTitle": "网络故障排查",
      "knowledgeType": "folder",
      "parentId": null,
      "status": "active"
    },
    {
      "itemId": "<itemId>",
      "kbId": "<kbId>",
      "itemTitle": "交换机升级手册.md",
      "knowledgeType": "document",
      "parentId": null,
      "status": "active"
    }
  ],
  "total": 12,
  "pageNo": 1
}
```

### 6.9 ragCreateTextItem — 创建文本知识对象（v1.4 新增）

通过 API 推送文本内容创建知识对象，支持指定父文件夹和标签。适用于 AI 自动沉淀知识场景。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "kbId": {
      "type": "string",
      "description": "目标知识库 ID（Snowflake 19 位字符串）"
    },
    "kbCode": {
      "type": "string",
      "description": "v1.5 新增 目标知识库编码，与 kbId 同时传时 code 优先"
    },
    "itemTitle": {
      "type": "string",
      "description": "知识对象标题"
    },
    "knowledgeType": {
      "type": "string",
      "enum": ["document", "faq", "incident", "case", "ticket"],
      "description": "知识类型：document / faq；API 推送另接受 incident / case / ticket"
    },
    "content": {
      "type": "string",
      "description": "文本内容"
    },
    "parentId": {
      "type": "string",
      "description": "父文件夹 ID（Snowflake 19 位字符串），0 或空表示根目录"
    },
    "tags": {
      "type": "array",
      "items": { "type": "string" },
      "description": "标签列表"
    },
    "contentType": {
      "type": "string",
      "enum": ["text/plain", "text/markdown"],
      "description": "内容类型，默认 text/plain"
    },
    "description": {
      "type": "string",
      "description": "摘要描述"
    },
    "decayModel": {
      "type": "string",
      "enum": ["EXP", "GAUSS", "LOGISTIC", "LINEAR", "NONE"],
      "description": "v1.6 新增 衰减函数类型，默认 EXP。EXP: 指数衰减（先快后慢）/ GAUSS: 高斯衰减（前期稳定后期加速）/ LOGISTIC: 逻辑衰减（临界点急剧衰减）/ LINEAR: 线性衰减（匀速下降）/ NONE: 不衰减"
    },
    "decayHalfLifeDays": {
      "type": "integer",
      "description": "v1.6 新增 半衰期天数，知识可信度衰减到 50% 所需天数，默认 365"
    },
    "initialConfidence": {
      "type": "number",
      "description": "v1.6 新增 初始可信度 [0, 1]，写入时对知识质量的评估，默认 1.0"
    },
    "staleThreshold": {
      "type": "number",
      "description": "v1.6 新增 过时判定阈值 [0, 1]，freshness 低于此值视为已过时，默认 0.2"
    }
  },
  "required": ["kbId", "itemTitle", "knowledgeType", "content"]
}
```

**返回结果**

```json
{
  "itemId": "<itemId>",
  "taskCode": "PARSE_20260715_001",
  "status": "accepted"
}
```

> 创建后异步执行解析→向量化→索引流程，可通过 `ragGetItemProgress` 查询处理进度。

---
	
### 6.10 ragSystemHealth — 系统健康检查（v1.8 新增）

检查 RAG 平台服务是否正常运行。建议调用方在首次使用 MCP 工具前调用此工具确认服务可用。

**inputSchema**

```json
{
  "type": "object",
  "properties": {}
}
```

> 该工具不需要任何参数。

**返回结果**

```json
{
  "status": "UP",
  "service": "ai-rag-service-java",
  "timestamp": 1751443200000
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `status` | string | 服务状态：`UP` |
| `service` | string | 服务名称 |
| `timestamp` | long | 当前服务器时间戳（毫秒） |

> **使用建议**：调用方 Agent 可在引入 MCP 客户端并建立连接后首次调用 `ragSystemHealth`，确认返回 `status=UP` 后再进行后续检索/问答操作。若调用失败或超时，说明服务不可用，应暂停后续调用并向用户提示。

---

### 6.11 ragListModels — 查询可用模型列表（v1.9 新增）

查询 RAG 平台已配置的可用模型列表，按类型（embedding/reranker/file_processing/llm）分组返回。包含模型编码、名称、提供商、默认维度、最大 Token 数、API 地址（脱敏，不返回真实 API Key）等信息。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "modelType": {
      "type": "string",
      "enum": ["embedding", "reranker", "file_processing", "llm"],
      "description": "模型类型过滤（可选）。不传则返回全部类型的模型。embedding: 向量嵌入模型 / reranker: 重排序模型 / file_processing: 文件处理模型 / llm: 大语言模型"
    }
  }
}
```

> 该工具无必填参数，不传 `modelType` 时返回所有类型的模型。

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 10,
  "method": "tools/call",
  "params": {
    "name": "ragListModels",
    "arguments": {
      "modelType": "llm"
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "models": {
    "embedding": [
      {
        "id": 1,
        "modelCode": "bge-m3",
        "modelName": "BGE-M3",
        "modelType": "embedding",
        "provider": "OpenAI",
        "defaultDimension": 1024,
        "maxTokens": 8192,
        "isDefault": true,
        "isEnabled": true,
        "description": "BGE-M3 多语言向量模型",
        "sortOrder": 1,
        "apiUrl": "https://api.example.com/v1/embeddings",
        "apiKeyConfigured": true,
        "extConfig": {}
      }
    ],
    "reranker": [
      {
        "id": 2,
        "modelCode": "bge-reranker-v2-m3",
        "modelName": "BGE Reranker V2 M3",
        "modelType": "reranker",
        "provider": "Jina",
        "defaultDimension": null,
        "maxTokens": 8192,
        "isDefault": true,
        "isEnabled": true,
        "description": "BGE 多语言重排序模型",
        "sortOrder": 1,
        "apiUrl": "https://api.example.com/v1/rerank",
        "apiKeyConfigured": true,
        "extConfig": {}
      }
    ],
    "file_processing": [],
    "llm": [
      {
        "id": 3,
        "modelCode": "qwen3-32b",
        "modelName": "Qwen3-32B",
        "modelType": "llm",
        "provider": "OpenAI",
        "defaultDimension": null,
        "maxTokens": 32768,
        "isDefault": true,
        "isEnabled": true,
        "description": "通义千问3 32B 大语言模型",
        "sortOrder": 1,
        "apiUrl": "https://api.example.com/v1/chat/completions",
        "apiKeyConfigured": true,
        "extConfig": {"temperature": 0.7}
      }
    ]
  },
  "totalCount": 3
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `models` | Object | 按模型类型分组的模型列表，key 为 embedding/reranker/file_processing/llm |
| `models.{type}[]` | Array | 该类型的模型数组 |
| `models.{type}[].id` | Long | 模型自增 ID |
| `models.{type}[].modelCode` | String | 模型编码（唯一标识） |
| `models.{type}[].modelName` | String | 模型显示名称 |
| `models.{type}[].modelType` | String | 模型类型：embedding / reranker / file_processing / llm |
| `models.{type}[].provider` | String | 模型提供商 |
| `models.{type}[].defaultDimension` | Integer | 默认向量维度（仅 embedding 类型有值，其余为 null） |
| `models.{type}[].maxTokens` | Integer | 最大 Token 数 |
| `models.{type}[].isDefault` | Boolean | 是否为该类型的默认模型 |
| `models.{type}[].isEnabled` | Boolean | 是否启用 |
| `models.{type}[].description` | String | 模型描述 |
| `models.{type}[].sortOrder` | Integer | 排序序号 |
| `models.{type}[].apiUrl` | String | 模型 API 地址（脱敏：仅返回地址，不泄漏 API Key） |
| `models.{type}[].apiKeyConfigured` | Boolean | 是否已配置 API Key；**密钥值（明文/密文）不通过 MCP 输出** |
| `models.{type}[].extConfig` | Object | 扩展配置（如 temperature、top_p 等） |
| `totalCount` | Integer | 启用的模型总数 |

---

### 6.12 ragGetModel — 获取默认模型配置（v1.9 新增）

按类型获取 RAG 平台的默认模型完整配置信息。返回当前生效的默认模型编码、名称、提供商、参数等，用于调用方了解当前正在使用的模型。

**inputSchema**

```json
{
  "type": "object",
  "properties": {
    "modelType": {
      "type": "string",
      "enum": ["embedding", "reranker", "file_processing", "llm"],
      "description": "模型类型（必填）。embedding: 向量嵌入模型 / reranker: 重排序模型 / file_processing: 文件处理模型 / llm: 大语言模型"
    }
  },
  "required": ["modelType"]
}
```

**调用示例**

```json
{
  "jsonrpc": "2.0",
  "id": 11,
  "method": "tools/call",
  "params": {
    "name": "ragGetModel",
    "arguments": {
      "modelType": "llm"
    }
  }
}
```

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "modelType": "llm",
  "found": true,
  "model": {
    "id": 3,
    "modelCode": "qwen3-32b",
    "modelName": "Qwen3-32B",
    "modelType": "llm",
    "provider": "OpenAI",
    "defaultDimension": null,
    "maxTokens": 32768,
    "isDefault": true,
    "isEnabled": true,
    "description": "通义千问3 32B 大语言模型",
    "sortOrder": 1,
    "apiUrl": "https://api.example.com/v1/chat/completions",
    "apiKeyConfigured": true,
    "extConfig": {"temperature": 0.7}
  }
}
```

**返回结果（无默认模型）**

```json
{
  "modelType": "file_processing",
  "found": false,
  "message": "未找到类型为 file_processing 的已启用模型"
}
```

> 当指定类型下无启用模型时，返回 `found: false`，`message` 中包含错误提示信息。

| 字段 | 类型 | 说明 |
|---|---|---|
| `modelType` | String | 查询的模型类型 |
| `found` | Boolean | 是否找到对应模型 |
| `model` | Object | 模型配置对象（`found=true` 时存在） |
| `model.id` | Long | 模型自增 ID |
| `model.modelCode` | String | 模型编码（唯一标识） |
| `model.modelName` | String | 模型显示名称 |
| `model.modelType` | String | 模型类型：embedding / reranker / file_processing / llm |
| `model.provider` | String | 模型提供商 |
| `model.defaultDimension` | Integer | 默认向量维度（仅 embedding 类型有值） |
| `model.maxTokens` | Integer | 最大 Token 数 |
| `model.isDefault` | Boolean | 是否为该类型的默认模型 |
| `model.isEnabled` | Boolean | 是否启用 |
| `model.description` | String | 模型描述 |
| `model.sortOrder` | Integer | 排序序号 |
| `model.apiUrl` | String | 模型 API 地址（脱敏：仅返回地址，不泄漏 API Key） |
| `model.apiKeyConfigured` | Boolean | 是否已配置 API Key（不返回真实 Key） |
| `model.extConfig` | Object | 扩展配置（如 temperature、top_p 等） |
| `message` | String | 错误提示信息（`found=false` 时存在） |

### 6.13 ragListTags — 发现知识库标签（v2.1 新增）

发现指定知识库内可用的标签及其文档数，用于在按标签检索（`ragSearch.tags`）或写入标签（`ragCreateTextItem.tags`）前确认合法标签名，避免猜测不存在的标签。能力位：`read_items`。

**请求参数**

| 参数 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `kbId` | String | 否 | 知识库 ID（Snowflake 19 位字符串） |
| `kbCode` | String | 否 | 知识库编码（如 `sys_a_kb`）；与 `kbId` 同时传时 **code 优先** |
| `keyword` | String | 否 | 标签名关键字过滤，大小写不敏感；不传返回全部标签 |

> `kbId` 与 `kbCode` 至少传一个，两者都不传返回 `BAD_REQUEST`；知识库编码不存在返回 `RESOURCE_NOT_FOUND`。

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "kbId": "1001",
  "tags": [
    { "name": "故障排查", "docCount": 12 },
    { "name": "升级", "docCount": 5 }
  ],
  "total": 2
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `kbId` | String | 解析后的知识库 ID |
| `tags` | Array<Object> | 标签列表 |
| `tags[].name` | String | 标签名，可直接传给 `ragSearch.tags` / `ragCreateTextItem.tags` |
| `tags[].docCount` | Integer | 使用该标签的文档数 |
| `total` | Integer | 标签总数 |

### 6.14 ragGetItemProgress — 查询知识对象入库进度（v2.2 新增）

在 `ragCreateTextItem` 之后确认解析、分片与索引是否完成。能力位：`ingest`；受当前身份与 API Key 知识库白名单双重约束。

**请求参数**

| 参数 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `itemId` | String | 是 | 知识对象 ID（Snowflake 19 位字符串），即 `ragCreateTextItem` 返回的 `itemId` |

**返回结果**（`content[0].text` 反序列化后）

```json
{
  "itemId": "20001",
  "taskStatus": "processing",
  "progress": 60,
  "currentStage": "embedding",
  "currentStageLabel": "向量化",
  "stalled": false,
  "errorCode": null,
  "errorMessage": null,
  "stages": [
    { "stage": "parse", "label": "解析", "status": "success" },
    { "stage": "embedding", "label": "向量化", "status": "processing" }
  ]
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `itemId` | Long/String | 知识对象 ID |
| `taskStatus` | String | 任务状态（pending / processing / success / failed 等） |
| `progress` | Integer | 进度百分比（0–100） |
| `currentStage` | String | 当前阶段标识 |
| `currentStageLabel` | String | 当前阶段中文标签 |
| `stalled` | Boolean | 是否疑似卡住（阶段长时间无推进） |
| `errorCode` | String | 错误码；无错误为 `null` |
| `errorMessage` | String | 受控错误摘要；无错误为 `null` |
| `stages` | Array<Object> | 各阶段进度明细（stage / label / status） |

> 本工具只暴露用户可查看的最小安全切片，不返回内部任务号、文件标识或完整任务载荷。

### 6.15 ragGraphQuery — 图谱分析查询（v2.2 新增）

基于知识图谱（Neo4j）回答实体关系、影响面、依赖链路等结构化问题，返回分析答案、子图节点/边与证据片段三部分。能力位：`retrieve`。适用场景："X 系统升级会影响哪些模块"、"A 故障与 B 配置之间有什么关联"、检索式问答难以覆盖的多跳关系推理。

**请求参数**

| 参数 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `query` | String | 是 | 自然语言分析问题，如 "升级 ECP 会影响哪些组件" |
| `kbId` | Long | 否 | 限定知识库 ID；不传则跨库分析 |
| `sourceKind` | String | 否 | 图谱来源过滤：`inferred`（推断图谱）/ `declared`（声明式关系） |
| `analysisGoal` | String | 否 | 分析目标（影响答案生成策略）：`impact_analysis` / `dependency` / `root_cause` / `overview` |
| `maxHops` | Integer | 否 | 最大遍历跳数，默认 3，范围 1–5 |
| `nodeLimit` | Integer | 否 | 返回节点数上限，默认 50 |
| `needEvidence` | Boolean | 否 | 是否返回证据片段，默认 `true` |
| `allowedRelations` | Array<String> | 否 | 关系类型白名单，如 `["depends_on", "relates_to"]` |

**返回结果**（`GraphQueryResponse`，`content[0].text` 反序列化后）

| 字段 | 类型 | 说明 |
|---|---|---|
| `plan` | Object | 查询规划：意图、来源、分析目标、候选实体、未识别术语与遍历上限（limits: maxHops/nodeLimit/edgeLimit/pathLimit/evidenceLimit） |
| `graph` | Object | 子图：`nodes`、`edges`、`paths`、`graphText`、`truncated` |
| `impactSummary` | Object | 影响面摘要：锚点实体、是否部分覆盖、直接/间接/上下文受影响项 |
| `evidence` | Array<Object> | 图证据片段：来源、锚点、itemId/chunkId、标题、snippet、来源引用、版本、状态、路径实体 |
| `searchResults` | Array<SearchHitVO> | 普通检索补充结果，与图关系严格隔离 |
| `sourceResults` | Object | 分来源事实分区：`declared` / `inferred`，两者绝不合并 |
| `ragSupplement` | Object | 正文检索补充（referenceOnly，不构成图谱关系或确认影响结论） |
| `answer` | String | 分析答案文本 |
| `answerStatus` | String | 答案状态（如 `not_requested` / 已生成） |
| `warnings` | Array<String> | 告警提示 |

> 图谱分析与 HTTP `POST /rag/graph-query` 共用同一套单知识库授权与敏感范围校验；声明式事实、推断事实与正文检索补充分区返回，弱证据不会被误读为确定影响。

---

## 6.16 MCP Resource — Codex 兼容方案（v1.6 新增）

### 背景

部分 MCP 客户端（如 Codex agent）在调用 MCP 服务时走 MCP Resource API（`resources/list` + `resources/read`），而非 Tool API（`tools/list` + `tools/call`）。为兼容此类客户端，RAG 平台将 **6 个核心能力**以 ResourceTemplate 方式暴露，使得通过 `resources/read` 也能完成检索、取详情、列知识库、列文件夹、创建文本对象等操作。URI 模板中的 `{变量}` 在列表返回和实际调用时会被替换为具体值。

> 资源模板覆盖的是核心子集（6 个），并非工具全量（15 个）。完整能力（问答 `ragAnswer`、需求对齐 `ragAsk`/`ragGetReply`、模型查询 `ragListModels`/`ragGetModel`、标签 `ragListTags`、入库进度 `ragGetItemProgress`、图谱 `ragGraphQuery`、健康检查 `ragSystemHealth`）请使用 Tool API，或关注后续版本扩展。

### 6.16.1 资源列表

采用 MCP `resources/templates/list` 兼容方案，客户端通过 `resources/read` 调用时 URI 中的模板变量和查询参数均可正确匹配。

**Request**：

```json
{ "jsonrpc": "2.0", "id": 1, "method": "resources/templates/list" }
```

> 注：某些客户端库会以 `resources/list` 发起请求，服务端同样会返回 ResourceTemplate 列表，兼容两种调用方式。

**Response**：

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "resourceTemplates": [
      {
        "uriTemplate": "rag://search{?*}",
        "name": "rag-search",
        "description": "RAG 语义检索。query 必填，kbCodes/kbIds 至少传一个，可选 topK/searchMode/needRerank 等",
        "mimeType": "application/json"
      },
      {
        "uriTemplate": "rag://items/{itemId}{?*}",
        "name": "rag-get-item",
        "description": "按 ID 获取知识对象详情。{itemId} 为 Snowflake 19 位字符串",
        "mimeType": "application/json"
      },
      {
        "uriTemplate": "rag://items/{itemId}/chunks{?*}",
        "name": "rag-get-item-chunks",
        "description": "按 ID 获取知识对象分块列表",
        "mimeType": "application/json"
      },
      {
        "uriTemplate": "rag://kbs{?*}",
        "name": "rag-list-kbs",
        "description": "查询有权限的知识库列表。可选参数: status/keyword/pageNo/pageSize",
        "mimeType": "application/json"
      },
      {
        "uriTemplate": "rag://kbs/{kbId}/items{?*}",
        "name": "rag-list-folder-items",
        "description": "查询指定知识库内某文件夹下的子对象列表。可选参数: kbCode/parentId/knowledgeType/pageNo/pageSize",
        "mimeType": "application/json"
      },
      {
        "uriTemplate": "rag://items/create{?*}",
        "name": "rag-create-text-item",
        "description": "创建文本知识对象。参数: kbId/kbCode/itemTitle/knowledgeType/content/parentId/tags/contentType/description",
        "mimeType": "application/json"
      }
    ]
  }
}
```

### 6.16.2 Resource 详细说明

#### rag://search — 语义检索

URI 格式：`rag://search?query={检索问题}&kbIds={id1,id2}&kbCodes={code1,code2}&topK={条数}&searchMode={模式}&needRerank={true/false}`

> 注意：`kbCodes` 与 `kbIds` 至少传一个，不支持全知识库搜索。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `query` | string | **是** | — | 检索问题或关键词 |
| `kbIds` | string | 条件必填 | — | 限定知识库 ID，逗号分隔 |
| `kbCodes` | string | 条件必填 | — | 知识库编码，逗号分隔，优先级高于 kbIds |
| `topK` | int | 否 | 10 | 返回条数上限（1-100） |
| `searchMode` | string | 否 | `hybrid` | 召回模式：`vector` / `keyword` / `title_tag` / `hybrid` |
| `needRerank` | boolean | 否 | `true` | 是否启用 ReRank 重排序 |
| `scoreThreshold` | double | 否 | — | 检索得分阈值 [0,1] |
| `vectorTopK` / `bm25TopK` / `titleTopK` | int | 否 | — | 对应召回候选数 |
| `vectorWeight` / `bm25Weight` / `titleWeight` | double | 否 | — | 对应融合权重 [0,1] |
| `rerankTopN` | int | 否 | — | ReRank 排序后保留条数 |
| `tags` | string | 否 | — | 标签筛选，逗号分隔（v1.9） |
| `freshnessPreset` | string | 否 | `standard` | 知识新鲜度预设：`realtime` / `recent` / `standard` / `longterm` / `permanent`（v1.6） |
| `minFreshness` | double | 否 | — | 最小新鲜度阈值 [0,1]（v1.6） |
| `searchIntent` | string | 否 | `balanced` | 检索意图预设：`precise` / `overview` / `troubleshoot` / `quick_fact` / `balanced`（v1.7） |
| `contextWindow` | int | 否 | 0 | 分块上下文窗口大小，返回命中分块前后 N 个相邻分块（v1.7） |
| `relationshipExpansion` | object | 否 | 关闭 | 声明式关系扩展（高级，默认关闭；Tool 参数；启用需 enabled=true + sourceNamespace + anchorEntityIds，范围同 HTTP 文档；仅做关系候选补充与去重，不等同于 ragGraphQuery） |

**示例**：`rag://search?query=如何配置网络&kbCodes=sys_a_kb&topK=5`

返回：`{ "hits": [...], "total": N, "query": "..." }`

---

#### rag://items/{itemId} — 获取知识对象详情

URI 格式：`rag://items/{itemId}`，其中 `{itemId}` 为 Snowflake 19 位字符串。

**示例**：`rag://items/2077775792980877314`

返回：`KnowledgeItemDetailVO` JSON（标题、类型、摘要、状态等）。

---

#### rag://items/{itemId}/chunks — 获取知识对象分块列表

URI 格式：`rag://items/{itemId}/chunks`，其中 `{itemId}` 为 Snowflake 19 位字符串。

**示例**：`rag://items/2077775792980877314/chunks`

返回：`{ "itemId": "...", "chunks": [...], "total": N }`

---

#### rag://kbs — 查询知识库列表

URI 格式：`rag://kbs?status={状态}&keyword={关键词}&pageNo={页码}&pageSize={每页条数}`

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `status` | string | 否 | — | 状态筛选：`active` / `archived` / `disabled` |
| `keyword` | string | 否 | — | 名称关键字 |
| `pageNo` | int | 否 | 1 | 页码 |
| `pageSize` | int | 否 | 20 | 每页条数 |

**示例**：`rag://kbs?status=active&keyword=系统`

返回：`{ "list": [...], "total": N, "pageNo": 1 }`

---

#### rag://kbs/{kbId}/items — 查询文件夹下子对象

URI 格式：`rag://kbs/{kbId}/items?kbCode={编码}&parentId={父ID}&knowledgeType={类型}&pageNo={页码}&pageSize={每页条数}`

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `kbId` (路径) | string | **是** | — | Snowflake 19 位字符串 |
| `kbCode` | string | 否 | — | 知识库编码，优先级高于路径 kbId |
| `parentId` | string | 否 | 根目录 | 父文件夹 ID，`0`=根目录 |
| `knowledgeType` | string | 否 | — | `document` / `faq` / `folder` / `image` |
| `pageNo` | int | 否 | 1 | 页码 |
| `pageSize` | int | 否 | 20 | 每页条数 |

**示例**：`rag://kbs/20744.../items?parentId=0&knowledgeType=document`

返回：`{ "list": [...], "total": N, "pageNo": 1 }`

---

#### rag://items/create — 创建文本知识对象

URI 格式：`rag://items/create?kbId={知识库ID}&itemTitle={标题}&knowledgeType={类型}&content={内容}&kbCode={编码}&parentId={父ID}&tags={标签}&contentType={内容类型}&description={描述}`

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `kbId` | string | **是** | — | 目标知识库 Snowflake 19 位 ID |
| `itemTitle` | string | **是** | — | 知识对象标题 |
| `knowledgeType` | string | **是** | — | `document` / `faq`；API 推送另接受 `incident` / `case` / `ticket` |
| `content` | string | **是** | — | 文本内容 |
| `kbCode` | string | 否 | — | 知识库编码，优先级高于 kbId |
| `parentId` | string | 否 | 根目录 | 父文件夹 ID |
| `tags` | string | 否 | — | 标签列表，逗号分隔 |
| `contentType` | string | 否 | `text/plain` | `text/plain` 或 `text/markdown` |
| `description` | string | 否 | — | 摘要描述 |

**示例**：`rag://items/create?kbId=20744...&itemTitle=测试文档&knowledgeType=document&content=文档正文`

返回：`{ "itemId": "...", "taskCode": "...", "status": "accepted" }`

> 上述 6 个资源均受 API Key 能力守卫（`ApiKeyCapabilityGuard`）约束：`ragSearch` 要求 `retrieve`，`ragListKbs` 要求 `list_kbs`，`ragGetItem`/`ragGetItemChunks`/`ragListFolderItems` 要求 `read_items`，`ragCreateTextItem` 要求 `ingest`，受限 Key 越权时返回 403。这与 Tool API 的能力校验完全一致。

---


## 7. 客户端接入指南

### 7.1 Claude Desktop

编辑 `claude_desktop_config.json`（通常在 `%APPDATA%\Claude\` 下）：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp",
      "headers": {
        "Authorization": "Bearer sk-rag-xxxxxxxx"
      }
    }
  }
}
```

重启 Claude Desktop 后，在对话中即可使用工具（如 `ragSearch` 检索知识库）。

### 7.2 Cursor

在 Cursor 的 MCP 配置中添加：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp",
      "headers": {
        "Authorization": "Bearer sk-rag-xxxxxxxx"
      }
    }
  }
}
```

### 7.3 自研 Agent（HTTP 调用）

如果自研 Agent 不支持原生 MCP，可通过 HTTP 直接发送 JSON-RPC 请求：

```bash
# 1. 握手
curl -X POST https://your-rag-platform.com/ai-rag-service-java/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"clientInfo":{"name":"MyAgent","version":"1.0"}}}'

# 2. 获取工具列表
curl -X POST https://your-rag-platform.com/ai-rag-service-java/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

# 3. 调用检索
curl -X POST https://your-rag-platform.com/ai-rag-service-java/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"ragSearch","arguments":{"query":"交换机升级失败","topK":10}}}'
```

### 7.4 Python SDK 示例

```python
import requests

BASE_URL = "https://your-rag-platform.com"
HEADERS = {
    "Content-Type": "application/json",
    "Authorization": "Bearer sk-rag-xxxxxxxx"
}

def mcp_call(method: str, params: dict = None) -> dict:
    payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": method,
        "params": params or {}
    }
    resp = requests.post(f"{BASE_URL}/ai-rag-service-java/mcp", json=payload, headers=HEADERS)
    resp.raise_for_status()
    return resp.json()

# 初始化
mcp_call("initialize", {"protocolVersion": "2025-03-26", "capabilities": {"tools": {}}, "clientInfo": {"name": "MyApp", "version": "1.0"}})

# 检索
result = mcp_call("tools/call", {"name": "ragSearch", "arguments": {"query": "设备故障排查", "topK": 10}})
print(result["result"]["content"][0]["text"])
```

---

## 8. 工具速查

| 工具名 | 功能 | 必填参数 | 可选参数 |
|---|---|---|---|
| `ragSearch` | 语义检索 | `query` | `kbIds`, `kbCodes`, `topK`, `searchMode`, `needRerank`, `vectorTopK`, `bm25TopK`, `titleTopK`, `vectorWeight`, `bm25Weight`, `titleWeight`, `rerankTopN`, `scoreThreshold`, `tags`, `freshnessPreset`, `minFreshness`, `searchIntent`, `contextWindow`, `relationshipExpansion`, `filters`, `exclude`, `sortBy`, `returnFields`, `resultView` |
| `ragAnswer` | **v2.0 开放** 基于 RAG 知识库问答 | `query` | `kbIds`, `topK`, `withReferences`, `searchOverrides` |
| `ragGetItem` | 获取知识对象详情 | `itemId` | — |
| `ragGetItemChunks` | 获取知识对象分块列表 | `itemId` | — |
| `ragListTags` | **v2.1 新增** 发现知识库内标签及文档数 | — | `kbId`, `kbCode`, `keyword` |
| `ragListKbs` | **v1.4 新增** 查询知识库列表 | — | `status`, `keyword`, `pageNo`, `pageSize` |
| `ragListFolderItems` | **v1.4 新增** 查询文件夹下子对象 | `kbId` | `kbCode`, `parentId`, `knowledgeType`, `pageNo`, `pageSize` |
| `ragCreateTextItem` | **v1.4 新增** 创建文本知识对象 | `kbId`, `itemTitle`, `knowledgeType`, `content` | `kbCode`, `parentId`, `tags`, `contentType`, `description`, `decayModel`, `decayHalfLifeDays`, `initialConfidence`, `staleThreshold` |
| `ragGetItemProgress` | **v2.2 新增** 查询知识对象入库进度（需 `ingest` 能力） | `itemId` | — |
| `ragAsk` | **v1.8 新增** AI-to-AI 需求对齐（提交问题） | `question`, `questionType`, `callerSystem` | `priority`, `relatedDocuments`, `context`, `followUpTo` |
| `ragGetReply` | **v1.8 新增** AI-to-AI 需求对齐（查询回复） | `questionId` | — |
| `ragSystemHealth` | **v1.8 新增** 系统健康检查 | — | — |
| `ragListModels` | **v1.9 新增** 查询可用模型列表 | — | `modelType` |
| `ragGetModel` | **v1.9 新增** 获取默认模型配置 | `modelType` | — |
| `ragGraphQuery` | 知识图谱自然语言分析（需 `retrieve` 能力） | `query` | `kbId`, `sourceKind`, `analysisGoal`, `maxHops`, `nodeLimit`, `needEvidence`, `allowedRelations` |

> 工具按 API Key 能力位授权；`ragCreateTextItem` 与 `ragGetItemProgress` 同属 `ingest` 能力，且后者受知识库白名单与文档归属双重约束。

---

## 附录A 枚举值速查

### A.1 来源类型（sourceType）

| code | 中文 | 说明 |
|---|---|---|
| `upload` | 本地上传 | 通过前端页面上传文件 |
| `manual_input` | 人工录入 | 前端手动输入文本/问答对 |
| `feishu` | 飞书 | 飞书文档同步 |
| `confluence` | Confluence | Confluence 页面同步 |
| `url_import` | URL 导入 | 单个公开网页受控抓取 |
| `api_push` | API 推送 | 第三方系统通过 API 推送 |
| 其他 | 扩展连接器 | 由连接器扩展点接入的自定义类型 |

### A.2 分块类型（chunkType）

| code | 中文 |
|---|---|
| `text` | 文本 |
| `table` | 表格 |
| `faq` | 问答对 |
| `title` | 标题 |
| `image` | 图片 |
| `code` | 代码 |
| `semantic` | 语义块 |
| `policy_clause` | 政策条款 |

### A.3 检索模式（searchMode）

| code | 中文 |
|---|---|
| `vector` | 向量检索 |
| `keyword` | 关键词检索 |
| `title_tag` | 标题标签检索 |
| `hybrid` | 混合检索（默认） |
