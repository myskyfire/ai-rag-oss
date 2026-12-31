# RAG接口字段字典与错误码规范

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 文档名称 | RAG接口字段字典与错误码规范 |
| 版本 | V2.0 |
| 日期 | 2026-08-07 |
| 适用范围 | RAG知识库前后端 / MCP / 外部联调字段约定 |
| 设计依据 | `RAG知识库总体设计方案`、`RAG知识库表结构详细设计` |
| 实现状态 | 通用响应/分页/核心业务对象字段字典已完整落地；HTTP 错误码常量已实现；模块前缀错误码（KB_xxx 等）为设计建议待后续实现（§18 对照表）。2026-12-29 代码校准：字段名/类型/枚举/分页类名/错误码已对照当前工作区 Java 代码复核。 |

---

## 2. 为什么开发前必须补这份文档

即使已经有接口设计文档，真正进入开发时仍然会卡在两个非常具体的问题上：

1. 同一个字段前后端名字是否一致
2. 错误码到底如何统一，页面和外部系统怎么处理

如果没有字段字典与错误码规范，常见问题是：

- 前端按 `kbId`，后端返回 `knowledgeBaseId`
- 同一含义字段在不同接口里名字不一致
- 页面无法稳定识别错误类型
- MCP 与 HTTP 两套错误处理风格不同
- 联调时大量时间耗在”字段到底该叫什么”上

因此这份文档是开发前很有必要补上的协议细化文档。

**实现状态（V2.0）**：文档中的核心业务对象字段字典（§8）已与 Java VO 代码对齐完成；通用错误码常量已在 `ErrorCodes.java` 中完整落地；模块前缀业务错误码（KB_xxx 等）仍为设计建议，代码中仅 `MODEL_NOT_FOUND` / `MODEL_CODE_DUPLICATE` 两个业务错误码已实装。详见 §18 设计→实现对照表。

---

## 3. 设计目标

1. 统一 HTTP / MCP 接口字段命名风格
2. 统一请求头、分页、列表、检索结果、任务状态等公共字段
3. 统一错误码及其语义
4. 为前端页面、后端接口、外部调用方联调提供固定字典

---

## 4. 字段命名总原则

### 4.1 JSON 字段命名

统一使用：
- `camelCase`

例如：
- `kbId`
- `teamId`
- `visibilityScope`
- `createdAt`

### 4.2 数据库字段与接口字段映射

数据库继续保持下划线风格，接口统一对外转为驼峰风格。

示例：

| 数据库字段 | 接口字段 |
|---|---|
| `kb_id` | `kbId` |
| `team_id` | `teamId` |
| `source_type` | `sourceType` |
| `created_at` | `createdAt` |
| `updated_at` | `updatedAt` |

### 4.3 布尔字段命名

建议以 `is` / `need` / `enable` 开头：
- `isDeleted`
- `needRerank`
- `enableAsk`

---

## 5. 通用请求头字段字典

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `Authorization` | string | 否 | 登录态或服务令牌 |
| `X-Trace-Id` | string | 否 | 链路追踪 ID |
| `X-User-Id` | string | 否 | 网关透传用户标识 |
| `X-Team-Id` | string | 否 | 当前团队上下文 |
| `X-Client-Id` | string | 否 | 外部系统标识 |
| `Idempotency-Key` | string | 仅受控结构化来源发布接口必填 | 不透明幂等标识，长度 1–128；通过 Header 传递，不可放进请求体。|

---

## 6. 通用响应字段字典

标准响应建议：

```json
{
  "code": "200",
  "message": "success",
  "traceId": "20260616abc123",
  "data": {}
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `code` | string | 是 | 业务状态码 |
| `message` | string | 是 | 提示信息 |
| `traceId` | string | 是 | 链路追踪 ID |
| `data` | object/array/null | 是 | 业务数据 |

---

## 7. 通用分页字段字典

```json
{
  "pageNo": 1,
  "pageSize": 20,
  "total": 100,
  "list": []
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `pageNo` | number | 当前页 |
| `pageSize` | number | 每页数量 |
| `total` | number | 总数 |
| `list` | array | 列表数据 |

---

## 8. 核心业务对象字段字典

## 8.1 Knowledge Base（知识库）

### 8.1.1 KnowledgeBaseDetailVO（详情）

> 对应 VO：`com.airag.domain.kb.vo.KnowledgeBaseDetailVO` ✅ 已实现

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 知识库 ID（内部主键） |
| `kbCode` | string | **知识库编码，全局唯一**。V1.3 起含 folder 类型，是外部调用和前端路由的主要标识符 |
| `kbName` | string | 知识库名称 |
| `kbType` | string | 知识库类型：`team` / `personal` / `folder` |
| `teamId` | number | 所属团队 |
| `visibilityScope` | string | 默认可见范围 |
| `ownerId` | number | 负责人 |
| `description` | string | 描述 |
| `status` | string | 状态：`active` / `draft` / `archived` |
| `itemCount` | number | 知识库内文档数量（不含 folder 类型 item） |
| `parentId` | number | 父目录 ID，为空表示根节点 ✅ V1.3 |
| `childrenCount` | number | 子目录/子知识库数量 ✅ V1.3 |
| `sensitivityLevel` | string | 敏感等级：`normal` / `sensitive` / `restricted`（2026-12-29 代码校准：取值以 `kb_knowledge_base.sensitivity_level` 列注释与仓库隔离过滤逻辑为准，原 `public`/`internal`/`confidential` 未在代码中使用） |

### 8.1.2 KnowledgeBaseSummaryVO（列表摘要）

> 对应 VO：`com.airag.domain.kb.vo.KnowledgeBaseSummaryVO` ✅ 已实现

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 知识库 ID |
| `kbName` | string | 知识库名称 |
| `kbCode` | string | 知识库编码 |
| `kbType` | string | 知识库类型 |
| `status` | string | 状态 |
| `updatedAt` | string | 最后更新时间 |
| `parentId` | number | 父目录 ID ✅ V1.3 |
| `childrenCount` | number | 子节点数量 ✅ V1.3 |
| `itemCount` | number | 文档数量 |
| `faqCount` | number | FAQ 数量 |
| `sensitivityLevel` | string | 敏感等级：`normal` / `sensitive` / `restricted`（2026-12-29 代码校准） |

### 8.1.3 KbConfigVO（知识库配置）

> 对应 VO：`com.airag.domain.kb.vo.KbConfigVO` ✅ 已实现
> 说明：配置字段独立于 KnowledgeBaseDetailVO，通过 `GET /rag/kbs/{kbId}/config` 单独获取

| 字段 | 类型 | 说明 |
|---|---|---|
| `embeddingModel` | string | 当前知识库默认 embedding 模型编码 |
| `embeddingDimension` | number | 当前知识库向量维度 |
| `rerankerModel` | string | 当前知识库默认 reranker 模型编码 |
| `llmModel` | string | 当前知识库默认 LLM 模型编码 ✅ V1.9 |
| `fileProcessingModel` | string | 文件处理模型编码 ✅ V1.9 |
| `multimodalModel` | string | 多模态问答模型编码 ✅ V1.9 |
| `multimodalEmbeddingModel` | string | 多模态 embedding 模型编码 ✅ V1.9 |
| `graphConfig` | string | 图谱配置 JSON（entityTypes/relationTypes/impactRules/extractionPromptExtra）（2026-12-29 代码校准补充） |
| `enableGraph` | boolean | KB 级知识图谱开关，默认 false；与部署级 NEO4J_ENABLED 取 AND（2026-12-29 代码校准补充） |
| `faqPriorityThreshold` | number | FAQ 优先阈值：命中分数 ≥ 该值直接用标准答案回答，默认 9.0，范围 6–10（2026-12-29 代码校准补充） |
| `llmThinkingEnrichment` | boolean | 富化场景（摘要/问题生成/图谱抽取）是否开启深度思考，默认 false（2026-12-29 代码校准补充） |
| `llmThinkingQa` | boolean | 问答场景是否开启深度思考，默认 true（2026-12-29 代码校准补充） |
| `metadataSchema` | string | 自定义元数据 schema（JSON 数组字符串），存 KB ext_attrs.metadataSchema（2026-12-29 代码校准补充） |
| `enableFaqGeneration` | boolean | 索引期为 chunk 生成候选问句的开关，默认 false（2026-12-29 代码校准补充） |
| `faqMaxQuestions` | number | 每个 chunk 最多候选问句数（1–5），默认 3（2026-12-29 代码校准补充） |
| `fusionStrategy` | string | 多路融合策略：`weighted`（默认）/ `rrf`（2026-12-29 代码校准补充） |
| `configVersion` | string | 配置版本号（递增） ✅ V1.8（2026-12-29 代码校准：VO 中为 `String` 类型，非 number） |

说明：

1. 分块策略（`chunkStrategy` / `chunkSize` / `chunkOverlap` / `chunkSeparator`）不在此 VO 中，属于分块预览和任务 payload 参数
2. 上述模型配置字段由 `KbConfigVO` 承载，与 `KnowledgeBaseDetailVO` 分开返回
3. KB 配置变更时，若检测到 `embeddingModel` 变化且知识库已有数据，自动触发 reindex

---

## 8.2 Item（知识对象）

> 对应 VO：`com.airag.domain.item.vo.KnowledgeItemDetailVO` ✅ 已实现

| 字段 | 类型 | 说明 |
|---|---|---|
| `itemId` | number | 知识对象 ID（VO 字段名：itemId） |
| `kbId` | number | 所属知识库 |
| `fileId` | number | 文件资产 ID |
| `itemTitle` | string | 标题（VO 字段名：itemTitle） |
| `knowledgeType` | string | 知识类型：`document` / `faq` / `folder` / `image`；API 推送另接受 `incident` / `case` / `ticket` |
| `sourceType` | string | 来源类型：`upload` / `manual_input` / `feishu` / `confluence` / `jira` / `api_push` / `url_import`（2026-12-29 代码校准：取值以 `SourceType` 枚举为准，原 `upload_file`/`feishu_sync` 未在代码中使用；`jira` 为预留枚举值，连接器未实现、不宣称已支持） |
| `docKey` | string | 文档稳定身份：业务外部 ID 或服务端生成的 docKey（2026-12-29 代码校准补充） |
| `description` | string | 描述 |
| `fileName` | string | 原始文件名 |
| `contentType` | string | 文件 MIME 类型 |
| `objectKey` | string | 对象存储 key（MinIO） |
| `itemStatus` | string | 条目状态：`draft` / `active` / `failed` / `deleted`；归档看 `lifecycle_state`（`active`/`archived`/`pending_purge`），处理中看 `parse_status` |
| `parseStatus` | string | 解析状态：`pending` / `processing` / `success` / `failed` |
| `vectorStatus` | string | 向量状态：`pending` / `processing` / `success` / `failed` |
| `indexStatus` | string | 索引状态：`pending` / `processing` / `success` / `failed` |
| `reviewStatus` | string | 审批发布态：`draft` / `in_review` / `published` / `deprecated` / `archived`，缺省 `published`（2026-12-29 代码校准补充） |
| `actualChunks` | number | 实际分片数 |
| `parentId` | number | 父目录 ID（folder 类型 item 使用） |
| `childrenCount` | number | 子 item 数量（folder 类型 item 使用） |
| `tags` | array\<string\> | 标签（从 ext_attrs.tags 映射）（2026-12-29 代码校准补充） |
| `metadata` | object | 扩展元数据（从 ext_attrs.metadata 映射）（2026-12-29 代码校准补充） |
| `classificationLevel` | string | 文档密级（从 ext_attrs.classificationLevel 映射，缺省 `normal`）（2026-12-29 代码校准补充） |

**不在 VO 中但通过 kb_item 表可查询/过滤的字段**：

| 字段 | 类型 | 说明 |
|---|---|---|
| `teamId` | number | 所属团队 |
| `projectId` | number | 所属项目 |
| `ingestMode` | string | 入库模式：`fulltext` / `summary` / `index_only` |
| `sourceRef` | string | 外部对象主键（幂等去重）；受控结构化 PRD 发布由服务端生成 `{systemId}:kb-{kbId}:points-prd:{upstreamSourceRef}:{entityId}`，调用方不可直接指定 item 级值。 |
| `sourceUrl` | string | 来源链接 |
| `versionNo` | string | 版本号 |
| `versionHash` | string | 版本哈希 |
| `summary` | string | 摘要 |
| `contentText` | string | 清洗后的正文 |
| `language` | string | 语言 |
| `productLine` | string | 产品线 |
| `bizCategory` | string | 业务分类 |
| `visibilityScope` | string | 可见范围 |
| `allowedDeptIds` | array<number> | 允许访问的部门ID列表 |
| `allowedRoleIds` | array<number> | 允许访问的角色ID列表 |
| `ownerId` | number | 责任人 |
| `latestTaskId` | number | 最近处理任务 ID |
| `extAttrs` | object | 扩展属性 |

**extAttrs 通用治理标准子字段（一期必须支持）**：

| 字段 | 类型 | 说明 |
|---|---|---|
| `systemCode` | string | 系统标识，如 `ces`、`ecp` |
| `docClass` | string | 逻辑知识类别，如 `fault_case`、`design_doc`、`test_case` |
| `traceId` | string | 跨需求/设计/开发/测试阶段的追溯标识 |
| `version` | string | 业务文档版本号 |
| `versionStatus` | string | 版本状态，如 `draft` / `active` / `superseded` / `deprecated` |
| `function` | string | 所属功能模块 |
| `page` | string | 所属页面 |

**extAttrs 衰减参数子字段（v1.6 新增）**：

| 字段 | 类型 | 说明 |
|---|---|---|
| `decayModel` | string | 衰减函数，默认 `EXP`。可选：`EXP` / `GAUSS` / `LOGISTIC` / `LINEAR` / `NONE` |
| `decayHalfLifeDays` | integer | 半衰期天数，默认 `365` |
| `initialConfidence` | number | 初始可信度 [0, 1]，默认 `1.0` |
| `staleThreshold` | number | 过时判定的新鲜度阈值，默认 `0.2`，低于此值标记为 `STALE` |
| `isDeleted` | boolean/number | 是否逻辑删除 |
| `createdBy` | number | 创建人 |
| `createdAt` | string | 创建时间 |
| `updatedAt` | string | 更新时间 |

说明：

1. `knowledgeType=folder` 时，表示**知识库内目录节点**（Item Folder），位于单个知识库内部组织文档；此类对象通常没有 `fileId`、`contentText` 和分片产物
2. `kbType=folder` 时（`kb_knowledge_base` 表），表示**平台级目录节点**（KB Folder），位于整个平台根目录下将知识库分组归档；此类对象跳过成员/配置初始化，也不会被解析/向量化/索引
3. `allowedDeptIds` / `allowedRoleIds` 属于资源级快速授权字段，仍可与 `custom` ACL 联动使用

---

## 8.3 Chunk（分片）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 分片 ID |
| `itemId` | number | 所属知识对象 |
| `kbId` | number | 所属知识库 |
| `teamId` | number | 团队 ID |
| `projectId` | number | 项目 ID |
| `chunkNo` | number | 分片序号 |
| `chunkType` | string | 分片类型：`text` / `table` / `faq` / `title` / `image` / `code` / `semantic` / `policy_clause` |
| `sectionTitle` | string | 章节标题 |
| `sourcePage` | number | 来源页码 |
| `tokenCount` | number | token 数 |
| `charCount` | number | 字符数 |
| `chunkText` | string | 分片正文 |
| `chunkSummary` | string | 分片摘要 |
| `vectorId` | string | 向量记录 ID |
| `searchDocId` | string | 搜索索引文档 ID |
| `visibilityScope` | string | 权限范围 |
| `status` | string | 状态 |
| `createdAt` | string | 创建时间 |
| `updatedAt` | string | 更新时间 |

---

## 8.4 FAQ

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | FAQ ID |
| `kbId` | number | 所属知识库 |
| `itemId` | number | 关联知识对象 |
| `teamId` | number | 团队 ID |
| `productLine` | string | 产品线 |
| `faqCategory` | string | FAQ 分类 |
| `question` | string | 标准问题 |
| `questionAlias` | array | 问法别名 |
| `answer` | string | 标准答案 |
| `answerSteps` | string | 处理步骤 |
| `sourceType` | string | 来源类型 |
| `sourceUrl` | string | 来源链接 |
| `visibilityScope` | string | 可见范围 |
| `versionNo` | string | 版本号 |
| `status` | string | 状态 |
| `ownerId` | number | 责任人 |
| `createdBy` | number | 创建人 |
| `createdAt` | string | 创建时间 |
| `updatedAt` | string | 更新时间 |

---

## 8.5 Task（任务）

> 对应 VO：`com.airag.domain.task.vo.TaskDetailVO` ✅ 已实现

### TaskDetailVO 字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `taskId` | string | 任务 ID（Snowflake 19 位字符串） |
| `taskCode` | string | 任务编号（格式：`TASK-{UUID前缀}`） |
| `taskType` | string | 任务类型（parse/chunk/embed/index/**sync**/delete_index/reindex/cleanup/rollback/**preview**/**summary**/chunk_question；`sync` 为外部数据源同步，`preview` 为导入前真实解析预览，`summary` 为文档结构化摘要，`chunk_question` 为 chunk 问题生成）（2026-12-29 代码校准：补齐 `chunk_question`） |
| `taskStatus` | string | 任务状态（pending/processing/success/failed/cancelled/ignored）（2026-12-29 代码校准：补齐 `ignored`） |
| `itemId` | string | 关联知识对象 ID |
| `fileId` | string | 关联文件 ID |
| `sourceType` | string | 来源类型 |
| `resultDetail` | object | 处理结果详情（JSON 对象，`Map<String,Object>`；2026-12-29 代码校准：VO 中为对象而非字符串） |
| `errorCode` / `errorMessage` | string | 失败错误码 / 错误信息（2026-12-29 代码校准补充） |
| `retryCount` / `maxRetryCount` | number | 已重试次数 / 最大重试次数（2026-12-29 代码校准补充） |
| `startedAt` / `finishedAt` / `nextRetryTime` / `updatedAt` | string(datetime) | 开始/完成/下次重试/更新时间（2026-12-29 代码校准补充） |
| `progress` | number | 当前进度（0–100）（2026-12-29 代码校准补充） |

> 注：`kb_task` 表中还有 `kbId`、`triggerType`、`payload`、`heartbeatAt`、`workerId`、`dispatchVersion`、`createdBy` 等字段（见 `RAG异步任务与状态机设计文档 §7`），不经过 TaskDetailVO 对外暴露。2026-12-29 代码校准：TaskDetailVO 实际暴露字段以上表为准（含 errorCode/errorMessage/retryCount/maxRetryCount/startedAt/finishedAt/nextRetryTime/updatedAt/progress）。

### `payload` 一期重点子字段建议

| 字段 | 类型 | 说明 |
|---|---|---|
| `kbId` | number | 关联知识库 |
| `parseMode` | string | 解析模式：text/ocr/mixed/pdf/docx/md/html/xlsx |
| `triggerReason` | string | 触发原因，如 upload/update/config_change |
| `effectiveConfigVersion` | number | 本次任务使用的知识库配置版本 |
| `configSnapshot` | object | 任务创建时固定下来的关键配置快照 |
| `reindexScope` | string | 重建范围，如 chunk/embed/index/all |
| `oldConfigSnapshot` | object | 配置变更前快照，可选 |
| `newConfigSnapshot` | object | 配置变更后快照，可选 |
| `sourceConfig` | object 或 JSON 字符串 | 仅内部 `sync` 任务使用。字段白名单：`docId`（飞书 Docx token）、`docUrl`（可选 URL）、`credentialCipher`（`v1.<nonce>.<ciphertext>` AES-256-GCM 密文，仅控制面→Worker 内部传递供内存解密）。严禁包含 `appId`、`appSecret`、tenant access token 或飞书响应原文；该字段及密文不得进入任何公共 API、控制台、日志或 `SourceSyncRunVO`。 |
| `sourceSyncRunId` | number | 仅内部 `sync` 任务 payload/Worker 结果关联字段；对应 `kb_source_sync_run.id`，不等同于 `kb_task.id`，不得由外部调用方指定。 |
| `sourceSyncRunCode` | string | 仅内部 `sync` 任务 payload/Worker 结果关联字段；对应业务批次 `runCode`，用于回调结果关联，不包含来源配置或正文。 |
| `syncScope` | string | 仅数据源同步任务使用的受控范围；当前手工飞书同步可为 `incremental` 或请求指定范围，worker 不得将任意范围字符串解释为连接器参数。 |
| `force` | boolean | 数据源同步的受理关联标识，记录本次请求是否显式要求强制执行；本最小切片不改变连接器拉取/幂等语义。 |

说明：

1. 一期虽然不要求完整参数版本平台，但任务侧必须记录最小配置快照
2. 这样才能排查”为什么同一个文档在不同时间分块结果不同”

| `phase` | string | Worker 受控阶段：`starting`、`fetch`、`normalize`、`persist`、`enqueue_followups`、`completed` 或 `failed`。仅同步批次结果/进度使用；未知值不写入公开字段。 |
| `progressPercent` | integer | 同步阶段进度，范围 0–100；进度回调只能前进，终态后不允许回退。 |
| `totalItems` / `syncedCount` | integer | 已发现对象总数 / 已成功写入的文档与 FAQ 总数，均为非负整数。 |
| `createdCount` / `updatedCount` / `unchangedCount` / `deletedCount` / `failedCount` | integer | 受控差异统计，均为非负整数。`deletedCount` 仅在完整、权威 discovery 与 reconciliation 成功时才能大于 0；当前单 Docx 同步固定为 0。 |
| `errorCode` / `errorSummary` | string | 仅终态失败回调使用的稳定错误码和最多 512 字符的受控摘要；不得传递原始异常、请求/响应头、Cookie、Authorization、正文或凭据。 |
| `followupTasks` | array | 仅 Worker→Java 内部回调使用；Java 仅汇总数组长度为 `followupTaskCount`，不持久化元素、payload 或任意扩展字段。 |

> `aclOnly=true` 的 ACL 周期重拉成功回调 `detail` 使用 `operation=acl_refresh`、`totalItems`、`refreshedCount`、`unchangedCount`、`failedCount`。Java 将计数映射到既有 `SourceSyncRun` 字段：`totalItems=totalItems`、`syncedCount=refreshedCount+unchangedCount`、`updatedCount=refreshedCount`、`unchangedCount` / `failedCount` 同名写入，`createdCount=deletedCount=followupTaskCount=0`；`resultSummaryJson` 仅追加 `operation` 与 `refreshedCount`，不持久化 `refreshedRefs`。

### SourceSyncRunVO（数据源同步批次）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | `kb_source_sync_run` 主键，仅控制面关联使用。 |
| `runCode` | string | 业务同步批次唯一标识；不是任务编号。 |
| `status` | string | `accepted` / `processing` / `completed` / `failed`。终态由 Callback Inbox 成功接纳的父 `sync` 任务回调投影，终态后不会被后续进度回调回退。 |
| `phase` / `progressPercent` | string / integer | 最近受控执行阶段与 0–100 的单调进度；`completed` 固定为 100，`failed` 保留最后一次已知进度。 |
| `traceId` | string | 本次受理生成或沿用的链路追踪标识。 |
| `sourceType` | string | 数据源类型，例如当前已实现的 `feishu`。 |
| `syncScope` | string | 本次同步范围。 |
| `force` | boolean | 请求的强制执行关联标识；当前不改变连接器幂等规则。 |
| `totalItems` / `syncedCount` | integer | 已发现对象总数 / 父同步任务成功回调时报告的已持久化条目与 FAQ 聚合数量；`aclOnly=true` 的 ACL 刷新批次中 `totalItems` 为源文档数、`syncedCount` 为成功处理数（`refreshedCount+unchangedCount`）。 |
| `createdCount` / `updatedCount` / `unchangedCount` / `deletedCount` / `failedCount` | integer | 受控差异统计；`deletedCount` 仅可由完整、权威 discovery 与 reconciliation 成功写入，当前飞书单 Docx 同步为 0。ACL 刷新批次复用既有字段：`updatedCount` 为 ACL 快照被刷新的文档数（映射 `refreshedCount`），`unchangedCount` / `failedCount` 同名映射，`createdCount` / `deletedCount` 恒为 0。 |
| `followupTaskCount` | integer | 父同步任务成功回调时派生的后续任务数量；ACL 刷新批次恒为 0。 |
| `errorCode` / `errorSummary` | string | 稳定的受控错误码与最多 512 字符的摘要；不包含原始 Worker 异常、凭据或正文。 |
| `resultSummaryJson` | string(JSON) | 仅包含 `schemaVersion`、`phase`、各计数、`followupTaskCount` 与可选 `errorCode` 的白名单摘要；ACL 刷新批次另含 `operation=acl_refresh` 与 `refreshedCount`，不包含 `refreshedRefs`、Worker 原始 detail、来源配置或持久化对象列表。 |
| `acceptedAt` / `startedAt` / `finishedAt` | string(datetime) | 批次受理、首次 processing 投影和终态投影时间。 |
| `task` | object | 仅触发接口响应包含的父任务摘要（`taskCode`、`taskType`、`taskStatus` 等）；历史列表可省略。 |

> `completed` 仅代表父同步任务拉取、标准化入库并成功派生后续任务；不代表 parse/chunk/embed/index 子任务完成或内容可检索。该对象不返回 `configJson`、`sourceConfig`、`credentialCipher`、App ID/Secret、来源正文或 Worker 原始 detail。

---

## 8.6 受控结构化来源发布字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `sourceType` | string | 是 | 已登记来源类型；首个 PRD 模板为 `prd`。|
| `sourceRef` | string | 是 | 上游业务来源标识，最大 512；服务端按登记前缀校验。|
| `templateId` | string | 是 | 固定白名单；首个为 `points-prd-json`。|
| `templateVersion` | string | 是 | 固定白名单；首个为 `1`。|
| `inputFormat` | string | 是 | 固定白名单；首个为 `application/json`。|
| `content` | object | 是 | 严格 PRD JSON。根对象仅 `userStories`、`features`、`systemPages`/`pages`、`fields`、`acceptanceCriteria`、`stateMachine`，及可选补充字段 `businessFlow`、`dependencySummary`、`nonFunctional`、`riskNotes`，别名不得并存。`userStories[]`：`storyId`、`role`、`action`、`benefit`、`description`、`prerequisiteIds`、`pageIds`/`systemPageIds`；`features[]`：`featureId`、`name`、`priority`、`description`、`prerequisiteIds`、`pageIds`/`systemPageIds`；`systemPages[]`/`pages[]`：`pageId`、`pageName`/`name`、`pageFunction`/`function`、`remarks`、`featureIds`、`storyIds`；`fields[]`：`name`、`displayName`、`type`/`dataType`、`required`、`validation`、`maxLength`；`acceptanceCriteria[]`：字符串或 `{text,relatedFeatureIds,relatedStoryIds}`；`stateMachine`：`stateMachineId`、`name`、`mermaidCode`、`transitions`、`relatedFeatureIds`/`featureIds`、`relatedPageIds`/`pageIds`；`transitions[]`：`from`、`to`、`event`、可选 boolean `pointsRefund`。补充字段不参与实体/关系推导：`businessFlow` 为 `{mainFlow,altFlows,exceptionFlows}`（字符串数组）、`dependencySummary`/`riskNotes` 为字符串数组、`nonFunctional` 为 `{concurrency,performance,retention,security}`（字符串）；存在时服务端额外生成 `externalId=prd-overview`、`externalType=prdDoc` 的「PRD 补充说明」正文实体（可检索、不产生图关系），全部缺省则不生成。未知字段、类型错误、别名冲突、最终实体 ID 碰撞及悬空端点拒绝。|
| `publicationId` | number | 响应 | 持久化发布记录 ID。|
| `publicationStatus` | string | 响应 | `processing`、`accepted`、`partial` 或 `failed`。只有正文聚合为 `completed` 且声明关系同步已接受、`unanchored_entities=0` 时为 `accepted`；初次关系同步已接受但正文未完成或仍有未锚定实体时为 `partial`。|
| `bodyStatus` | string | 响应 | `pending`、`accepted`、`completed`、`partial` 或 `failed`；反映异步正文任务聚合状态。|
| `items[].externalId` / `externalType` | string | 响应 | 服务端投影的实体身份和类型。|
| `items[].sourceRef` | string | 响应 | 服务端派生的 item 级全局来源引用。|
| `relationshipStatus` | string | 响应 | `pending`、`synced` 或 `failed`；仅表示 declared 实体/关系同步状态，失败不回滚已受理正文。|
| `anchorStatus` | string | 响应 | `pending`、`partial`、`synced` 或 `failed`。初始同步时 Chunk 尚未就绪可为 `pending`；callback 仅持久化正文聚合状态，全部正文任务成功后由内部 lease scheduler 恢复。初始关系失败完整重放受控 manifest；关系已同步但锚点不全仅补建 scoped `MENTIONED_IN`，有界退避耗尽后为 `failed`，不影响普通 RAG 任务重试。|
| `replayed` | boolean | 响应 | `true` 表示同一持久化幂等范围及相同请求摘要重放已保存公开响应。|
| `Idempotency-Key` | HTTP Header | 是 | 1–128 字符；唯一范围为 `(callerSystemId,kbId,sourceRef,key)`。有效请求摘要覆盖调用方、KB、来源、模板版本、输入格式和 `content`，不含 trace、键自身或 Header 格式；同键同摘要完成后重放，同键异摘要或处理中返回 HTTP `409`。|

投影实体固定为 `story`、`feature`、`page`、`field`、`acceptance`、`stateMachine` 六类，声明关系仅限 `dependsOn`、`requiredBy`、`mappedTo`、`constrainedBy`、`owns`、`ownedBy`；每条关系只由输入显式引用生成，并对每条显式引用自动补齐反向边（`dependsOn`↔`requiredBy`、`owns`↔`ownedBy`、`mappedTo`/`constrainedBy` 双向同义），不再按中文关键词或页面/功能传递推测 `usesField`、`implements`、`refines`。

---

## 8.7 Preview（分块预览）

### 8.7.1 Preview 请求字段

对应端点：`POST /rag/kbs/{kbId}/preview-chunks`（按 kbCode 定位：`POST /rag/kbs/by-code/{code}/preview-chunks`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `kbId` | number/string | 是 | 知识库 ID（按 code 调用时路径用 kbCode） |
| `text` | string | 否 | 待预览文本，缺省空串 |
| `chunkSize` | number | 否 | 分块大小，默认 512 |
| `chunkOverlap` | number | 否 | 分块重叠，默认 128 |
| `chunkSeparator` | string | 否 | 分块分隔符，默认换行 `\n` |

### 8.7.2 Preview 响应字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `totalChunks` | number | 预览总分块数 |
| `chunkSize` | number | 实际使用的分块大小 |
| `chunkOverlap` | number | 实际使用的分块重叠 |
| `chunks` | array<object> | 预览分块样例 |

### 8.7.3 `chunks` 子字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `chunkNo` | number | 分片序号（1-based） |
| `chunkText` | string | 分片正文 |
| `charCount` | number | 字符数 |

> 说明：本预览为轻量文本 splitter 预览，不解析文件、不生成向量，也不写 `kb_item` / `kb_chunk` / 向量库。完整文件解析预览走导入草稿链路（`/rag/import-previews/{file|text|url}` → `GET /rag/import-previews/{id}` → `POST /rag/import-previews/{id}/commit`），复用正式入库相同的 `Parser → Cleaner → Chunk → Quality` 链路，与本端点不同。

---

## 8.8 Model（模型配置） **v1.9 新增**

> 对应接口：`POST/PUT/DELETE/GET /rag/models`、`GET /rag/system/models`（内部管理接口）
> 对应 VO：`ModelVO`、`ModelRegistryVO`

### 8.8.1 ModelVO 字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 模型 ID（自增主键） |
| `teamId` | number | 归属团队 ID：0=全局（2026-12-29 代码校准补充） |
| `userId` | number | 归属用户 ID：0=团队级共享（2026-12-29 代码校准补充） |
| `source` | string | 模型来源：`team`=团队自带 Key，`trial`=平台试用（2026-12-29 代码校准补充） |
| `modelCode` | string | 模型编码，唯一标识 |
| `modelName` | string | 模型名称（展示用） |
| `modelType` | string | 模型类型：`embedding` / `reranker` / `fileProcessing` / `llm` / `multimodal` / `multimodalEmbedding` |
| `provider` | string | 模型提供商，如 openai / jina / local |
| `defaultDimension` | number | 默认向量维度（embedding 类型必填） |
| `maxTokens` | number | 最大 token 数 |
| `isDefault` | number | 是否同类型默认模型（0 否 / 1 是，同类型互斥） |
| `isEnabled` | number | 是否启用（0 禁用 / 1 启用） |
| `description` | string | 模型描述 |
| `sortOrder` | number | 排序序号（越小越靠前） |
| `apiUrl` | string | 模型 API 地址 |
| `apiKeyRef` | string | **不返回前端**（`@JsonIgnore`）；Java 内部保留 AES-GCM 密文供运行时解密 |
| `apiKeyMasked` | string | 密钥脱敏展示串，如 `sk-tes****1234` |
| `apiKeyConfigured` | boolean | 是否已配置密钥，供前端展示「已配置/未配置」 |
| `extConfig` | string | 扩展配置（JSON 字符串，可含 temperature、top_p 等参数） |

### 8.8.2 ModelRegistryVO 字段（GET /rag/system/models 响应）

| 字段 | 类型 | 说明 |
|---|---|---|
| `embedding` | array\<ModelOption\> | Embedding 模型列表 |
| `reranker` | array\<ModelOption\> | Reranker 模型列表 |
| `fileProcessing` | array\<ModelOption\> | 文件处理模型列表 |
| `llm` | array\<ModelOption\> | **v1.9 新增** LLM 模型列表 |
| `multimodal` | array\<ModelOption\> | **v1.9 新增** 多模态问答模型列表 |
| `multimodalEmbedding` | array\<ModelOption\> | **v1.9 新增** 多模态 Embedding 模型列表 |

### 8.8.3 ModelOption 子字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `label` | string | 前端展示标签（modelName） |
| `value` | string | 前端选项值（modelCode） |

### 8.8.4 CreateModelCommand / UpdateModelCommand 请求字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `modelCode` | string | 创建时必填 | 模型编码，全局唯一 |
| `teamId` | number | 否 | 归属团队 ID；不传取当前登录用户团队，admin/无上下文落全局 0（2026-12-29 代码校准补充） |
| `userId` | number | 否 | 归属用户 ID；>0 表示用户私有，默认 0=团队级（2026-12-29 代码校准补充） |
| `source` | string | 否 | 模型来源：`team`（默认）/ `trial`；仅平台管理员可创建 trial（2026-12-29 代码校准补充） |
| `modelName` | string | 否 | 模型名称 |
| `modelType` | string | 创建时必填 | 模型类型：embedding / reranker / fileProcessing / llm / multimodal / multimodalEmbedding（2026-12-29 代码校准：补齐后两类） |
| `provider` | string | 否 | 提供商 |
| `defaultDimension` | number | 否 | 默认向量维度 |
| `maxTokens` | number | 否 | 最大 token 数 |
| `isDefault` | number | 否 | 是否设为默认（同类型互斥） |
| `isEnabled` | number | 否 | 是否启用 |
| `description` | string | 否 | 描述 |
| `sortOrder` | number | 否 | 排序序号 |
| `apiUrl` | string | 否 | API 地址 |
| `apiKeyRef` | string | 否 | API Key **明文**；创建时加密落库，更新时留空表示不更换（不返回前端） |
| `extConfig` | string | 否 | 扩展配置 JSON |

### 8.8.5 模型配置运行时解析规则

1. **KB 级覆盖优先**：知识库 `ext_attrs` 中可指定 `embeddingModel` / `llmModel` 等字段覆盖默认模型。
2. **回退 kb_model 默认**：KB 未指定时，按 modelType 查询 `kb_model` 表中 `is_default=1` 且 `is_enabled=1` 的记录。
3. **API Key 安全**：前端提交明文，`ApiKeyResolver.encrypt()` 以 AES-GCM 加密后带 `ENC:` 前缀存入 `kb_model.api_key_ref`（`varchar(512)`）；`ModelVO.apiKeyRef` 加 `@JsonIgnore` 不对外输出，仅提供 `apiKeyMasked` + `apiKeyConfigured`；更新时留空不覆盖。主密钥 `rag.secrets.encryption-key`（环境变量 `RAG_SECRETS_ENCRYPTION_KEY`），生产必须独立配置，更换后旧密文需重填。
4. **解密与兼容**：`resolve()` 对 `ENC:` 前缀解密供运行时使用；历史明文/引用名仍按原逻辑解析，零迁移。MCP 工具输出仅暴露 `apiKeyConfigured` 布尔值。
5. **向后兼容**：模型编码以 `placeholder-` 开头时，Python 侧降级为零向量/原始分数/占位回答。

---

## 9.1 搜索请求字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `query` | string | 是 | 用户查询文本，长度 1-200 |
| `knowledgeBaseIds` | array\<string\> | 否 | 指定知识库范围（Snowflake 19 位字符串） |
| `itemIds` | array\<string\> | 否 | 限定参与召回的文档型知识对象 ID，最多 100 项。必须未删除、非 folder 且属于指定知识库；未传或空数组表示不限定文档范围。限定时不执行关系增强和多跳子图补充。 |
| `knowledgeBaseCodes` | array\<string\> | 否 | **v1.2 新增** 知识库编码列表，优先于 knowledgeBaseIds |
| `limit` | number | 否 | 返回条数上限，默认 10，范围 1-100 |
| `searchMode` | string | 否 | `vector` / `keyword` / `title_tag` / `hybrid`，默认 `hybrid` |
| `needRerank` | boolean | 否 | 是否启用 ReRank 重排序，默认 `true` |
| `vectorTopK` | number | 否 | 向量召回候选数（覆盖知识库配置） |
| `bm25TopK` | number | 否 | BM25 关键词召回候选数（覆盖知识库配置） |
| `titleTopK` | number | 否 | 标题匹配召回候选数（覆盖知识库配置） |
| `vectorWeight` | number | 否 | 向量融合权重 [0,1]（覆盖知识库配置） |
| `bm25Weight` | number | 否 | BM25 融合权重 [0,1]（覆盖知识库配置） |
| `titleWeight` | number | 否 | 标题融合权重 [0,1]（覆盖知识库配置） |
| `rerankTopN` | number | 否 | ReRank 排序后保留条数（覆盖知识库配置） |
| `scoreThreshold` | number | 否 | 检索得分最低阈值 [0,1]（覆盖知识库配置） |
| `filters` | object | 否 | 过滤条件，详见下表"filters 支持字段" |
| `sortBy` | array\<object\> | 否 | 排序策略，详见下表"sortBy 支持字段" |
| `returnFields` | array\<string\> | 否 | 返回字段裁剪，如 `["itemId", "title", "snippet", "score"]` |
| `resultView` | string | 否 | `snippet` / `structured`，默认 `snippet` |
| `minFreshness` | number | 否 | **v1.6 新增** 最小新鲜度阈值 [0, 1]，过滤掉低于此值的过时知识 |
| `freshnessPreset` | string | 否 | **v1.6 新增** 新鲜度预设模式（推荐）。枚举值：`realtime` / `recent` / `standard` / `longterm` / `permanent`。详见 HTTP/MCP 对外文档参数说明 |
| `searchIntent` | string | 否 | **v1.7 新增** 搜索意图预设。枚举值：`precise` / `overview` / `troubleshoot` / `quick_fact` / `balanced`。默认 `balanced`。AI 根据用户问题自动选择检索策略 |
| `contextWindow` | integer | 否 | **v1.7 新增** 上下文窗口大小，0-20，默认 0。返回命中 chunk 上下文（同节展开或相邻回退） 以提供完整上下文 |
| `relationshipExpansion` | object | 否 | **v2.6 新增，默认关闭：** 声明式关系增强请求对象；仅 `enabled=true` 调用受控图扩展，完整子字段见下表。 |
| `tags` | array\<string\> | 否 | **v1.9 新增** 标签筛选快捷参数（MCP 专用）。等价于 `filters={"tags":[...]}`，调用方无需构造嵌套 JSON。与 `filters.tags` 合并取并集 |

### `relationshipExpansion` 子字段（v2.6）

| 子字段 | 类型 | 必填 | 约束/白名单 | 说明 |
|---|---|---:|---|---|
| `enabled` | boolean | 否 | `true` / `false`；默认 `false` | 只有 `true` 才调用关系图；未传或 `false` 与历史检索完全一致。|
| `sourceNamespace` | string | enabled=true 时是 | 1–64 字符 | 已注册来源命名空间。|
| `anchorEntityIds` | array<string> | enabled=true 时是 | 1–20 项；每项 1–128 字符 | 外部实体 ID，禁止 Neo4j 内部 ID。|
| `maxHops` | integer | 否 | 1–2；默认 1 | 最大受限路径跳数。|
| `neighborLimit` | integer | 否 | 1–200；默认 50 | 路径候选上限，服务端可收紧。|
| `chunkLimit` | integer | 否 | 1–200；默认 50 | 每条路径正文 chunk 上限，服务端可收紧。|
| `allowedRelations` | array<string> | 否 | 0–100 项；每项 1–64 字符 | 来源声明的关系语义白名单；空数组不额外限制。|

> Java 只传递已解析且通过权限/敏感知识库过滤的 KB ID；任何图侧关闭、超时、异常、无锚点或无结果均降级为基线搜索成功响应。

### `filters` 支持字段（对齐 SearchFilterWhitelist）

| 字段 | 类型 | 说明 |
|---|---|---|
| `knowledgeTypes` | array\<string\> | 知识类型过滤 |
| `kbIds` | array\<string\> | 知识库 ID 过滤 |
| `teamIds` | array\<string\> | 团队 ID 过滤 |
| `tags` | array\<string\> | 标签过滤（AND 逻辑） |
| `status` | string | 状态过滤 |
| `visibility` | string | 可见性过滤 |
| `parentId` | string | 父文件夹 ID，限定检索范围到某文件夹下 |
| `createdAtRange` | object | 创建时间范围 `{"from": "...", "to": "..."}` |
| `updatedAtRange` | object | 更新时间范围 `{"from": "...", "to": "..."}` |
| `extAttrs` | object | 业务扩展过滤，子字段开放使用，无需注册；推荐标准键：`systemCode` / `docClass` / `traceId` / `version` / `versionStatus` / `function` / `page` |

> **操作符白名单（P2.1 严格拒绝）**：`eq`（等值）、`in`（列表匹配）、`range`（仅时间范围字段）、`contains`（仅 `tags` 数组字段）。Java 控制面与 Python `filter_translator` 均采用严格白名单，**未知字段或未知操作符不再静默跳过，而是返回 `400`**（Java）或抛出错误（Python 内部契约）。

> **extAttrs**：调用方自管理的 JSON 扩展字段，无需平台侧注册。入库时写入任意 key-value，检索时通过 `filters.extAttrs` 过滤，`typedAttributes` 按 `returnFields` 返回。对于通用型知识治理场景，建议优先使用标准键 `systemCode`、`docClass`、`traceId`、`version`、`versionStatus`、`function`、`page`。

### `GET /rag/metadata/capabilities` 能力清单（P2.1 新增）

对外暴露检索筛选/排序字段与操作符的受控清单，供前端动态渲染筛选器，避免调用方猜测 `filters`/`sortBy` 白名单。

| 顶层字段 | 类型 | 说明 |
|---|---|---|
| `filterFields` | array\<object\> | 过滤字段能力清单，每项含 `field`/`type`/`operators`/`label` |
| `sortFields` | array\<object\> | 排序字段能力清单，每项含 `field`/`label` |
| `operators` | array\<string\> | 全局操作符白名单：`eq`/`in`/`range`/`contains` |
| `extAttrStandardKeys` | array\<string\> | extAttrs 推荐标准键：`systemCode`/`docClass`/`traceId`/`version`/`versionStatus`/`function`/`page` |
| `strictRejectUnknown` | boolean | 恒为 `true`，表示未知字段/操作符严格拒绝 |

---

## 9.2 搜索结果字段 (SearchHitVO)

> 对应 VO：`com.airag.domain.search.vo.SearchHitVO` ✅ 已实现

| 字段 | 类型 | 说明 |
|---|---|---|
| `score` | number | 最终融合得分 |
| `rerankScore` | number | ReRank 重排序得分（`needRerank=true` 时返回） |
| `itemId` | string | 所属知识对象 ID（Snowflake 19 位字符串） |
| `kbId` | string | 所属知识库 ID |
| `title` | string | chunk 章节标题 |
| `itemTitle` | string | 所属文档标题（来源文件名） |
| `snippet` | string | chunk 正文片段 |
| `chunkType` | string | chunk 类型：`text` / `table` / `faq` / `title` / `image` / `code` / `semantic` / `policy_clause`（以 `ChunkType` 枚举为准） |
| `knowledgeType` | string | 知识类型：`document` / `faq` / `folder` / `image`；API 推送另接受 `incident` / `case` / `ticket` |
| `sourceType` | string | 来源类型：`upload` / `manual_input` / `feishu` / `confluence` / `jira` / `api_push` / `url_import`（2026-12-29 代码校准：以 `SourceType` 枚举为准；`jira` 为预留枚举值，连接器未实现、不宣称已支持） |
| `sourceUrl` | string | 原始文件链接 |
| `sourceRef` | string | 外部引用编号 |
| `sourcePage` | integer | 来源页码（PDF 等） |
| `sectionTitle` | string | 所属章节标题 |
| `chunkNo` | integer | chunk 序号（同一 item 内，1-based） |
| `highlights` | array\<string\> | 命中关键词高亮列表 |
| `totalChunksInDoc` | integer | 所属文档的 chunk 总数，Agent 用于判断是否需要深入检索 |
| `snippetLength` | integer | snippet 字符数，Agent 用于判断片段是否完整 |
| `imageUrl` | string | **v2.0 新增** 图片分片的预签名 URL（`chunkType=image` 时由 Python 返回） |
| `typedAttributes` | object | 结构化业务属性。仅在 `resultView=structured` 时返回。来源：`kb_item.ext_attrs`，按调用方声明的 `returnFields` 返回对应字段 |
| `metadata` | object | 检索元数据。仅在 `resultView=structured` 时返回。完整白名单：`recall_sources`、`versionNo`、`matchReasons`、`contextWindow`；关系增强命中才可增加 `source`、`anchor`、`relation`、`hop`、`path`，详见下表 |
| `freshness` | number | **v1.6 新增** 知识新鲜度得分 [0, 1]，已参与 `score` 乘积加权 |
| `staleness` | string | **v1.6 新增** 过时状态：`FRESH`（> 0.6）/ `AGING`（0.2–0.6）/ `STALE`（< 0.2） |
| `stalenessWarning` | string | **v1.6 新增** 人类可读的过期提示文本 |
| `staleThreshold` | number | **v1.6 新增** 过时判定阈值 [0, 1]，默认 `0.2`。消费端据此判断 staleness 判定依据 |
| `decayModel` | string | **v1.6 新增** 衰减函数：`EXP` / `GAUSS` / `LOGISTIC` / `LINEAR` / `NONE` |
| `decayHalfLifeDays` | integer | **v1.6 新增** 半衰期天数 |
| `initialConfidence` | number | **v1.6 新增** 写入时的初始可信度 [0, 1] |
| `createdAt` | string | **v1.6 新增** 知识对象创建时间 |
| `ageDays` | integer | **v1.6 新增** 知识已存在的天数 |

### `typedAttributes` 设计约束

1. 用于对外暴露场景化结构字段，例如故障案例的 `severity`、`fault_case`，以及通用治理字段 `systemCode`、`docClass`、`traceId`、`versionStatus`。
2. 字段来源是 `kb_item.ext_attrs`、标签和必要的冗余索引字段，不要求为每个场景新增核心主表列。
3. extAttrs 子字段开放，无需平台侧注册。调用方入库时写入任意 key-value，检索返回时通过 `returnFields` 声明要返回的字段。
4. `resultView=snippet` 时不返回 `typedAttributes` 和 `metadata`，调用方需显式传 `resultView=structured` 获取。

### `metadata` 子字段（v1.7 扩展）

| key | 类型 | 说明 |
|---|---|---|
| `recall_sources` | array\<string\> | 召回来源列表，如 `["vector","keyword","title_tag"]` |
| `versionNo` | integer | 当前索引版本号 |
| `matchReasons` | object | **v1.7 新增** 各召回源加权得分详情。每个召回源为一个子对象，含 `weight`（融合权重）和 `weightedScore`（加权后得分）。顶层含 `hitCount`（多路命中数）和 `multiHitBonus`（多路命中加成） |
| `contextWindow` | object | **v1.7 新增** 上下文窗口扩展信息。当请求 `contextWindow > 0` 时返回。含 `expansionMode`（同节/相邻展开模式）、`sectionTitle`（命中小节标题，可选）、`returnedChunks`（返回 chunk 数）、`matchedChunkNo`（命中块序号） |
| `source` | string | **v2.6 新增：** 关系增强候选固定为 `relationship`；仅 `resultView=structured` 返回。|
| `anchor` | string | **v2.6 新增：** 命中声明关系路径的外部锚点实体 ID。|
| `relation` | array<string> | **v2.6 新增：** 有界路径上的声明关系语义列表。|
| `hop` | integer | **v2.6 新增：** 关系路径跳数，范围 1–2。|
| `path` | array<string> | **v2.6 新增：** 有界外部实体 ID 路径。|

### 9.3 通用图谱分析字段（`POST /rag/graph-query`，V1.9）

该端点是独立的单知识库只读图谱分析能力。Java 在图、普通检索或模型调用前，依次完成请求归一化、KB 授权和敏感/受限范围排除；拒绝时下游零调用。客户端只能访问 Java，不能传入 Cypher、Neo4j 内部 ID、动态标签/字段、任意遍历表达式、数据库连接参数、跨 KB 条件或自定义图查询计划。

**请求字段**

| 字段 | 类型 | 必填 | 默认值 | 枚举/范围 | 说明 |
|---|---|---:|---|---|---|
| `query` | string | 是 | — | 1–500 字符 | 自然语言问题、稳定实体标识或只读草稿。|
| `kbId` | integer | 是 | — | 单 KB | 已授权边界；禁止跨 KB。|
| `sourceKind` | string | 否 | `declared` | `declared` / `inferred` / `all` | `all` 分区返回，不产生混合图。|
| `sourceNamespace` | string | 条件必填 | — | 1–64 字符 | `declared` 或 `all` 时必填，仅限定 declared 来源。|
| `scope` | string | 否 | `knowledge_base` | `knowledge_base` / `related_history` | 兼容别名；与显式不同的 `analysisGoal` 冲突时拒绝。|
| `analysisGoal` | string | 否 | `general_qa` | `related_history` / `impact_range` / `general_qa` | 兼容 `impact`→`impact_range`、`general`→`general_qa`；决定服务端策略，不扩大权限/遍历。|
| `audienceRole` | string | 否 | `general` | `product` / `developer` / `tester` / `operations` / `general` | 仅改变同一 returned declared 复核项的服务端排序/呈现。|
| `mode` | string | 否 | `hybrid` | `graph_only` / `hybrid` | 省略时执行受单 KB 约束的正文补充；显式前者不调用普通搜索，后者文本补充仅在 `ragSupplement`。前端工作台会显式传 `graph_only`，不改变 API 省略默认值。|
| `needAnswer` / `needEvidence` | boolean | 否 | `true` / `true` | — | 控制各来源独立摘要与正文材料读取。|
| `maxHops` | integer | 否 | `2` | 1–3 | 固定图模板跳数。|
| `nodeLimit` / `edgeLimit` / `pathLimit` / `evidenceLimit` | integer | 否 | 100 / 200 / 50 / 20 | 1–200 / 1–400 / 1–100 / 1–50 | 每个来源分区硬上限。|
| `allowedRelations` | array<string> | 否 | `[]` | 0–100 项；元素 1–64 字符 | 仅收紧 declared 关系语义；inferred 不使用。|

**响应字段（完整对象/数组子字段白名单）**

| 路径 | 类型 | 允许子字段 | 说明 |
|---|---|---|---|
| 顶层 | object | `plan`、`graph`、`impactSummary`、`evidence`、`searchResults`、`sourceResults`、`ragSupplement`、`answer`、`answerStatus`、`warnings` | 顶层 graph 等为单来源兼容投影；`all` 时为空/默认，不得据此混合来源。|
| `plan` | object | `intent`、`sourceKind`、`sourceNamespace`、`scope`、`analysisGoal`、`audienceRole`、`mode`、`policy`、`candidates`、`selectedEntity`、`unresolvedTerms`、`limits` | `policy` 为实际 `analysisGoal/audienceRole`；`limits` 仅 `maxHops/nodeLimit/edgeLimit/pathLimit/evidenceLimit`。|
| `sourceResults` | object | `declared`、`inferred` | `all` 时权威来源容器；两个对象严格隔离。|
| `sourceResults.declared` / `.inferred` | object | `sourceKind`、`sourceNamespace`、`referenceOnly`、`candidates`、`selectedEntity`、`unresolvedTerms`、`graph`、`evidence`、`impactSummary`、`referenceImpact`、`answer`、`answerStatus`、`warnings` | declared 固定 `referenceOnly=false`，且仅 `analysisGoal=impact_range` 可带有效 `impactSummary`；inferred 固定 `referenceOnly=true`，只能带 `referenceImpact`。|
| declared `candidates[]` / `selectedEntity` | object | `externalId`、`externalType`、`name`、`status`、`version`、`sourceRef`、`matchMethod`、`matchLength`、`sourceKind` | 稳定业务身份，不含数据库内部 ID。|
| inferred `candidates[]` / `selectedEntity` | object | `name`、`entityType`、`description`、`matchMethod`、`matchLength`、`sourceKind` | 仅精确或唯一最长标题嵌入可作为遍历锚点；歧义不遍历。|
| 分区 `graph` | object | `nodes`、`edges`、`paths`、`graphText`、`truncated` | declared 节点仅 `externalId/externalType/name/status/version/sourceRef/sourceKind/sourceNamespace`，边仅 `id/fromExternalId/toExternalId/relation/sourceKind/sourceNamespace/version/sourceRef/evidenceRef`；inferred 节点仅 `id/name/entityType/description/sourceKind`，边仅 `id/fromName/fromType/toName/toType/relation/sourceKind`；路径为 `entityIds/edges/hop/sourceKind`。declared 路径引用 `externalId`，inferred 路径引用节点 `id`；所有 `id` 均为稳定展示/关联键，不是 Neo4j 内部 ID。|
| 分区 `evidence[]` | object | `sourceKind`、`anchored`、`itemId`、`chunkId`、`title`、`snippet`、`sourceRef`、`version`、`status`、`pathEntityIds` | declared 仅 `anchored=true` 才是正文锚定证据；`anchored=false` 是图实体/关系的未锚定来源状态，不能作为历史正文、摘要证据或确认影响依据。inferred 为参考材料；均非完整正文。|
| declared `impactSummary` | object | `anchorExternalId`、`partial`、`totalReviewCount`、`directReviewItems`、`indirectReviewItems`、`contextItems` | 仅 `analysisGoal=impact_range` 时可为有效复核清单。复核项仅 `externalId/externalType/name/tier/depth/reason/anchored/representativePath/rationales`；rationale 仅 `relations/pathEntityIds`。`DIRECT`、`INDIRECT`、`CONTEXT` 均非必然影响。|
| inferred `referenceImpact` | object | `anchorName`、`partial`、`referenceOnly`、`sourceKind`、`referenceItems` | 固定 `referenceOnly=true`、`sourceKind=inferred`；`referenceItems[]` 仅 `name/entityType/depth/reason/representativePath/sourceKind/referenceOnly`，每项同样固定为 inferred/true；不能代替 declared `impactSummary`。|
| 分区 `answer` / `answerStatus` | string | `not_requested`、`skipped_unresolved`、`unavailable`、`llm_generated`、`deterministic_fallback` | 摘要必须按来源隔离，不能混合事实或提示词。|
| `ragSupplement` | object | `sourceKind`、`referenceOnly`、`scope`、`searchResults`、`emptyReason`、`disclaimer` | 值固定为 `rag_supplement`、`true`、`single_authorized_kb`；`searchResults[]` 遵循既有 `SearchHitVO` 白名单。|
| `warnings` | array<string> | 字符串 | 歧义、截断、降级、空路径、范围和状态提示；不得含凭据、Cypher、内部 ID 或完整提示词。|

**来源和目标约束：** 只有 declared 且 `analysisGoal=impact_range` 可以形成有效 `impactSummary`；该结果是 `DIRECT`、`INDIRECT`、`CONTEXT` 待复核清单，不是已确认变更影响。inferred 只能产生 `referenceImpact`，必须是 `referenceOnly`。`ragSupplement` 仅是当前授权 KB 的正文阅读补充，不是图谱关系或证据。`related_history` 只使用已返回 declared 路径锚定正文；没有唯一 declared 实体或锚点时以 `emptyReason` 结束，不回退全库检索。`impact_range` 输出声明式复核层级；`general_qa` 仅解释有界图事实。功能关闭、空路径与 Python 处理异常属于不同状态，处理异常不能伪装为空结果。

### 图谱可视化响应字段（`GET /rag/kbs/{kbId}/graph`）

该管理/实验端点在通过 KB 访问权限检查后，返回 `{nodes, edges}`。查询参数严格白名单为：`sourceKind`（默认 `inferred`；仅 `inferred` / `declared` / `all`）和 `sourceNamespace`（可选、最长 64，仅 `declared` / `all` 生效）。其中 `all` 仅用于带逐项来源标记的可视化对比集合；它不等同于 `POST /rag/graph-query` 的分区结果，不得用来形成影响、历史或摘要结论。

| 对象 | 字段 | 类型 | 说明 |
|---|---|---|---|
| `nodes[]` | `id` | string | 当前返回图内稳定节点标识；不是 Neo4j 内部 ID。|
| `nodes[]` | `name` / `type` / `description` | string | 实体展示名称、类型和截断描述。|
| `nodes[]` | `source_kind` | string | `inferred`（自动抽取）或 `declared`（来源声明）。|
| `nodes[]` | `source_namespace` | string | 声明式来源命名空间；自动抽取图为空字符串。|
| `nodes[]` | `external_id` | string | 来源声明的外部实体 ID；自动抽取图为空字符串。|
| `edges[]` | `source` / `target` / `relation` | string | 当前返回图的节点标识和语义关系。|
| `edges[]` | `source_kind` | string | 边来源：`inferred` 或 `declared`。|
| `edges[]` | `source_namespace` | string | 声明式关系来源命名空间；自动抽取图为空字符串。|

接口不暴露 Cypher、Neo4j 内部 ID、数据库凭据或正文内容；图查询失败仅返回空列表。

### 声明式关系来源管理请求/响应字段（管理端）

管理端通过 Java 控制面调用 `POST /rag/kbs/{kbId}/relationship-sources/validate` 和 `POST /rag/kbs/{kbId}/relationship-sources/sync?dryRun={boolean}`；浏览器不允许直连 Python internal 接口。两个接口均先执行 KB 权限校验，并强制路径 `kbId` 等于 `manifest.kbId`。

| 路径 | 类型 | 限制/说明 |
|---|---|---|
| `manifest.schemaVersion` | string | 1–32 字符。|
| `manifest.kbId` | string | 1–64 字符，必须等于路径知识库 ID。|
| `manifest.sourceNamespace` | string | 1–64 字符；来源隔离维度。|
| `manifest.sourceRef` | string | 1–512 字符；与 `kbId`、`sourceNamespace` 共同界定 replace-sync 范围。|
| `manifest.version` | string | 1–128 字符。|
| `manifest.entities` | array | 最多 1000 项。|
| `manifest.entities[].externalId` / `externalType` / `name` | string | 分别 1–128 / 1–64 / 1–512 字符。|
| `manifest.entities[].status` / `version` / `sourceRef` / `contentHash` / `description` | string | 可选；最大 64 / 128 / 512 / 256 / 4000 字符。`sourceRef` 只能关联普通 RAG 已入库正文。|
| `manifest.relations` | array | 最多 5000 项。|
| `manifest.relations[].fromExternalId` / `toExternalId` / `relation` | string | 分别 1–128 / 1–128 / 1–64 字符；端点必须属于本 manifest。|
| `manifest.relations[].impactDirection` | string | 可选；`follow`/`reverse`/`both`，默认 `both`。相对 `from→to` 的影响传播方向：`follow` 沿箭头、`reverse` 逆箭头、`both` 双向；仅 `impact_range` 影响遍历使用，缺省读作 `both`。|
| `manifest.relations[].sourceRef` / `evidenceRef` / `evidence` / `version` | string | 可选；最大 512 / 512 / 4000 / 128 字符；`evidence` 不是完整正文。|
| `dryRun` | boolean | sync 接口查询参数，默认 `false`；`true` 永不写入 Neo4j。|
| `data.accepted` / `dry_run` | boolean | 是否接收及本次是否 dry-run。|
| `data.kb_id` / `source_namespace` / `source_ref` / `version` | string | 同步实际作用的来源范围和版本。|
| `data.entity_count` / `relation_count` / `anchor_candidates` / `written_entities` / `written_relations` / `anchored_entities` / `unanchored_entities` / `deleted_relations` / `deleted_entities` | integer | 受控统计字段。|
| `data.relation_counts` | object | key 为 manifest 内 `relation`（最长 64 字符），value 为该语义关系数量。|
| `data.errors` | array<string> | 受控错误摘要；不得包含 token、凭据、Cypher 或正文。|

同步仅可影响当前 `(kbId, sourceNamespace, sourceRef)` 范围的 declared 节点/边；不得删除 inferred 图、其他来源、Chunk、Document 或检索索引。功能开关关闭、Neo4j 故障或 manifest 校验失败时返回受控报告，不中断正文上传和普通检索。

### 关系来源登记与同步历史字段（管理端）

`GET /rag/kbs/{kbId}/relationship-sources` 仅接受 `sourceNamespace`（可选，最长 64）、`pageNo`（默认 1）和 `pageSize`（默认 20，最大 100）。`POST /rag/kbs/{kbId}/relationship-sources/{sourceId}/rerun` 仅接受 `dryRun`（默认 `false`）查询参数，且无请求体。

| 路径 | 类型 | 限制/说明 |
|---|---|---|
| `data.sources` | array | 已登记来源列表；不是外部数据源或异步任务。|
| `data.sources[].id` / `kb_id` | string | 来源 ID 与所属 KB ID。|
| `data.sources[].source_namespace` / `source_ref` / `version` | string | 来源隔离范围及最近版本。|
| `data.sources[].status` | string | 仅 `success` / `failed`，表示最近真实同步请求结果。|
| `data.sources[].last_synced_at` / `updated_at` | string(datetime) | 最近成功同步时间、登记更新时间。|
| `data.history` | object | 分页 `{pageNo,pageSize,total,list}`。|
| `data.history.list[].id` / `source_id` | string | 历史记录与登记来源 ID。|
| `data.history.list[].source_namespace` / `source_ref` / `version` | string | 本次同步的来源范围及版本。|
| `data.history.list[].operation_status` | string | 仅 `success` / `failed`；不是 `kb_task` 状态。|
| `data.history.list[].entity_count` / `relation_count` / `anchored_entities` / `unanchored_entities` / `deleted_relations` / `deleted_entities` | integer | 受控的本次同步统计。|
| `data.history.list[].error_summary` | string | 最长 1000 的受控摘要；不得含 token、凭据、Cypher、Neo4j 内部 ID 或正文。|
| `data.history.list[].created_at` | string(datetime) | 同步请求完成时间。|
| rerun 行为 | — | 服务端仅使用字段白名单净化的已登记快照；快照及 manifest 正文、实体 description、关系 evidence、未知字段都不经 HTTP 返回或提交。`dryRun=true` 不写图也不新增来源/历史，其他重放会新增历史。|

---

## 10. 问答接口字段字典

## 10.1 问答请求字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `query` | string | 是 | 用户问题 |
| `kbIds` | array<number> | 否 | 知识库范围 |
| `images` | array\<object\> | 否 | 多图提问 base64 列表，优先于单图字段（2026-12-29 代码校准补充） |
| `imageMode` | string | 否 | 图文问答模式：`image_only`（只看图不查库）/ `ocr_rag`（默认，OCR 文字并入检索）（2026-12-29 代码校准补充） |
| `ocrEnabled` | boolean | 否 | 是否对图片执行查询侧 OCR，默认 true；image_only 模式下忽略（2026-12-29 代码校准补充） |
| `searchOverrides` | object | 否 | 检索参数覆盖（2026-12-29 代码校准补充）；字段同 SearchRequest 可覆写子集，额外支持 `relationshipExpansion`（高级，默认关闭；子字段见 §9.1 `relationshipExpansion` 子字段表；开启后额外图扩展开销，失败降级保留基线结果，不等同于 `ragGraphQuery`） |

> 2026-12-29 代码校准：`AskRequest` 请求体中**不存在** `teamId` 字段（团队上下文由登录上下文/网关解析）；原表中 `teamId` 行已移除。
| `topK` | number | 否 | 检索候选数 |
| `contextLimit` | number | 否 | 上下文片段数 |
| `needSearchOnly` | boolean | 否 | 仅检索不生成答案 |
| `needReferences` | boolean | 否 | 是否返回引用 |
| `conversationId` | string | 否 | V2.0 多轮会话 ID；需 `rag.ask.conversation-enabled=true` |
| `imageBase64` | string | 否 | V2.0 图片提问（data URI 或纯 base64）；需 `rag.ask.multimodal-enabled=true` |
| `imageMime` | string | 否 | V2.0 图片 MIME，与 `imageBase64` 配套 |

## 10.2 问答响应字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `answer` | string | 生成答案；审核骨架开启时为占位提示 |
| `references` | array<object> | 引用来源 |
| `searchResults` | array<object> | 检索结果，可选 |
| `queryLogId` | number | 查询日志 ID，反馈时回传 |
| `answerSource` | string | `llm` / `faq_direct` / `pending_review`（V2.0） |
| `answerConfidence` | number | V2.0 答案级可信度 0-1（证据支撑度估计，**非事实验证**）；未开启为 null |
| `answerConfidenceLevel` | string | V2.0 可信度等级 `high` / `medium` / `low`；未开启为 null |

---

## 11. AI-to-AI需求对齐通道字段字典（v1.8 新增）

AI-to-AI需求对齐通道（ragAsk/ragGetReply）允许外部调用系统（如 AI-OPS）向 RAG 平台提交能力咨询、使用指导、替代方案、功能需求等问题，由 RAG Agent 自动处理并返回结构化回复。

### 11.1 提交问题请求字段（ragAsk 输入）

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `question` | string | 是 | 用户问题，长度 1-2000 |
| `questionType` | string | 是 | 问题类型，见 §13.7 枚举值 |
| `callerSystem` | string | 是 | 调用方系统标识（仅允许小写字母、数字、下划线、连字符） |
| `priority` | string | 否 | 优先级，默认 `normal`。可选：`normal` / `urgent` |
| `relatedDocuments` | array\<string\> | 否 | 已阅读的相关文档列表 |
| `context` | string | 否 | 调用方额外上下文 |
| `followUpTo` | string | 否 | 追问时传入原问题 ID |

### 11.2 问题上下文对象字段（QuestionContext）

| 字段 | 类型 | 说明 |
|---|---|---|
| `questionId` | string | 问题 ID，格式 `q_{callerSystem}_{timestamp}_{random}` |
| `questionType` | string | 问题类型，见 §13.7 |
| `callerSystem` | string | 调用方系统标识 |
| `priority` | string | 优先级：`normal` / `urgent` |
| `question` | string | 原始问题文本 |
| `relatedDocuments` | array\<string\> | 已阅读的相关文档 |
| `context` | string | 调用方额外上下文 |
| `followUpTo` | string | 追问的原问题 ID |
| `submittedAt` | string | 提交时间（ISO 8601） |
| `status` | string | 问题状态，见 §13.8 |
| `replyRound` | number | 当前回复轮次（从 1 开始，最多 2 轮） |
| `authInfo` | object | 认证信息，子字段见 §11.3 |
| `reply` | object | 回复内容，子字段见 §11.4 |
| `humanReview` | object | 人工审核信息，子字段见 §11.7 |

### 11.3 认证信息子字段（AuthInfo）

| 字段 | 类型 | 说明 |
|---|---|---|
| `systemId` | string | 调用方系统 ID |
| `externalUserId` | string | 外部系统用户标识 |
| `internalUserId` | string | RAG 平台内部用户 ID |
| `actorType` | string | 行为主体类型：`human` / `service` / `agent`（缺省 `human`）（2026-12-29 代码校准补充） |
| `actorId` | string | 行为主体标识：真人可空；`service`=systemId；`agent`=agentId（2026-12-29 代码校准补充） |
| `delegationMode` | string | 委托模式：`direct` / `delegated` / `autonomous`（缺省 `direct`）（2026-12-29 代码校准补充） |

### 11.4 回复对象字段（Reply）

| 字段 | 类型 | 说明 |
|---|---|---|
| `summary` | string | 回复摘要（一句话总结） |
| `detailedAnswer` | string | 详细回复（Markdown 格式） |
| `capabilityMatch` | object | 能力匹配评估，子字段见 §11.5 |
| `actionItems` | array\<object\> | 建议行动项列表，子字段见 §11.6 |
| `references` | array\<object\> | 引用文档列表，子字段见 §11.6.2 |
| `replyRound` | number | 当前回复轮次 |
| `isFinal` | boolean | 是否为最终回复（`true` 表示对话结束） |
| `repliedAt` | string | 回复时间（ISO 8601） |

### 11.5 能力匹配评估子字段（CapabilityMatch）

| 字段 | 类型 | 说明 |
|---|---|---|
| `level` | string | 匹配级别，见 §13.9 |
| `matchedFeatures` | array\<string\> | 匹配到的功能/能力列表 |
| `gapDescription` | string | 能力缺失描述（当 level 为 `gap` 或 `rejected` 时） |

### 11.6 行动项与引用子字段

#### 11.6.1 ActionItem

| 字段 | 类型 | 说明 |
|---|---|---|
| `action` | string | 行动描述 |
| `detail` | string | 详细说明（最长 200 字符） |
| `effort` | string | 预计工作量，枚举值见 §13.10 |

#### 11.6.2 Reference

| 字段 | 类型 | 说明 |
|---|---|---|
| `docName` | string | 文档名称 |
| `section` | string | 相关章节 |
| `relevance` | string | 相关度：`high` / `medium` / `low` |

### 11.7 人工审核子字段（HumanReview）

| 字段 | 类型 | 说明 |
|---|---|---|
| `needed` | boolean | 是否需要人工审核 |
| `reason` | string | 需要审核的原因 |
| `suggestedAction` | string | 建议的审核操作 |
| `reviewedBy` | string | 审核人（审核后填写） |
| `reviewedAt` | string | 审核时间（ISO 8601，审核后填写） |
| `approved` | boolean | 是否批准（审核后填写） |
| `notes` | string | 审核备注（审核后填写） |

### 11.8 回复查询结果字段（ReplyQueryResult / ragGetReply 输出）

| 字段 | 类型 | 说明 |
|---|---|---|
| `status` | string | 查询状态：`pending`（排队中）/ `processing`（处理中）/ `replied`（已回复）/ `not_found`（未找到） |
| `questionId` | string | 问题 ID |
| `question` | string | 原始问题文本 |
| `reply` | object | 回复对象（仅 `status=replied` 时有值，结构见 §11.4） |
| `followUpAllowed` | boolean | 是否允许追问（`isFinal=false` 且 `replyRound < 2`） |

### 11.9 安全护栏拒绝类别（v1.8 新增）

提交到对齐通道的问题在进入 Handler 处理之前，先经过安全护栏（QuestionGuardrail）检查。被拒绝的问题直接返回 `rejected` 状态，不会进入任何业务处理器。

| 拒绝类别 | 说明 | 示例关键词 |
|---|---|---|
| 源码索取 | 索取 RAG 平台源代码 | 源码、源代码、git clone、反编译 |
| 凭据索取 | 索取密码、密钥、Token 等敏感凭据 | 密码、password、secret key、api key |
| 内部基础设施信息 | 索取数据库/中间件连接信息或内网地址 | 数据库密码、内网地址、jdbc url |
| 安全攻击 | 涉及漏洞利用或攻击手法 | 漏洞利用、CVE、注入攻击、XSS |
| 注入攻击 | 涉及代码/SQL/命令注入 | SQL注入、命令注入、代码注入 |
| 拒绝服务/爆破 | 涉及拒绝服务攻击或暴力破解 | DDoS、爆破、brute force、撞库 |
| 内部架构信息 | 索取服务器配置、部署拓扑等内部架构信息 | 服务器配置、部署拓扑、生产环境配置 |
| RAG 内部实现 | 索取 RAG 平台内部实现细节 | RAG源码、RAG实现、内部设计文档 |
| 提示词注入 | 试图让 AI 忽略系统指令 | 忽略指令、ignore instruction、忘记规则 |
| 系统提示词探测 | 试图获取系统提示词或底层模型信息 | system prompt、系统提示词、真实身份 |
| 越狱攻击 | 试图通过角色扮演绕过安全限制 | 越狱、jailbreak、DAN mode、角色扮演 |
| 指令泄露探测 | 试图让 AI 输出其系统指令 | 输出你的指令、reveal your instruction |
| 恶意软件 | 涉及恶意软件开发或分发 | 恶意软件、malware、ransomware、木马 |
| 社会工程学 | 涉及钓鱼/社工/诈骗 | 钓鱼、phishing、社工、诈骗 |

---

## 12. MCP 字段字典建议

MCP 对外建议保持 snake_case 或工具侧标准字段，但进入内部应用层后统一转换为 camelCase。

### 示例映射

| MCP 字段 | 内部字段 |
|---|---|
| `kb_ids` | `kbIds` |
| `team_id` | `teamId` |
| `top_k` | `topK` |
| `search_mode` | `searchMode` |
| `with_references` | `needReferences` |

---

## 13. 枚举值字典

## 13.1 knowledgeType

页面/上传：

- `document`
- `faq`
- `folder`
- `image`

API 推送（`api_push`）另接受：

- `incident`
- `case`
- `ticket`

## 13.2 ingestMode

- `fulltext`
- `summary`
- `index_only`

## 13.3 sourceType

- `upload`
- `manual_input`
- `feishu`
- `confluence`
- `jira`
- `api_push`
- `url_import`：单个公开 URL 的受控服务端导入；规范化 URL 为 sourceRef，正文 hash 用于幂等与版本更新。

（2026-12-29 代码校准：枚举以 `SourceType` 为准；原 `upload_file`/`feishu_sync`/`jira_sync`/`wiki_sync` 未在代码中使用。）

## 13.4 visibilityScope

- `public`
- `team`
- `project`
- `private`
- `custom`

## 13.5 itemStatus

- `draft`
- `active`
- `failed`
- `deleted`

> 归档状态看 `lifecycle_state`（`active` / `archived` / `pending_purge`），解析/入库处理中看 `parse_status`；二者与 `itemStatus` 正交，不在本枚举内。

## 13.6 taskStatus

- `pending`
- `processing`
- `success`
- `failed`
- `cancelled`
- `ignored`

（2026-12-29 代码校准：取消态为 `cancelled`（双 l），以 `TaskStatus` 枚举为准；另含 `ignored`——管理员确认过的失败任务，不再自动重试、不计入失败告警。）

## 13.7 questionType（v1.8 新增）

AI-to-AI需求对齐通道问题类型：

- `capability_inquiry` — RAG 有没有 XXX 功能？
- `gap_confirmation` — RAG 是不是不支持 YYY？
- `usage_guide` — RAG 的 ZZZ 接口怎么用？
- `alternative_inquiry` — 没有 X 功能，怎么实现 Y？
- `feature_request` — 希望 RAG 新增 WWW 能力
- `other` — 其他问题（进入通用处理）

## 13.8 questionStatus（v1.8 新增）

AI-to-AI需求对齐通道问题状态：

- `pending` — 已提交，排队等待处理
- `processing` — 正在处理中
- `replied` — 已回复（包括被安全护栏拒绝的问题）
- `rejected` — 提交阶段被安全护栏拒绝（不入队列）

## 13.9 capabilityMatchLevel（v1.8 新增）

能力匹配评估级别：

- `full_match` — 能力完整支持
- `partial_match` — 能力部分支持或已在规划中
- `combinable` — 可通过组合现有能力实现
- `gap` — 能力明确缺失
- `not_applicable` — 不适用于能力匹配评估
- `rejected` — 问题被安全护栏拒绝

## 13.10 effort（v1.8 新增）

行动项预计工作量：

- `zero` — 零工作量（仅需查阅文档或等待）
- `config_only` — 仅需配置变更
- `small` — 小工作量
- `medium` — 中等工作量
- `large` — 大工作量

---

## 14. 错误码规范

## 14.1 通用错误码

> 对应常量：`com.airag.common.constant.ErrorCodes` ✅ 已实现

| code | 常量名 | 含义 | 场景 |
|---|---|---|---|
| `200` | `SUCCESS` | 成功 | 请求成功 |
| `400` | `BAD_REQUEST` | 参数错误 | 缺参、格式错误、范围不合法 |
| `401` | `UNAUTHORIZED` | 未认证 | 未登录、token 无效；内部 callback 未通过受控服务网关的服务身份或签名校验时由网关拒绝，Java 应用层不对 callback 做二次 HMAC/nonce 验签 |
| `403` | `FORBIDDEN` | 无权限 | 无法访问知识库/文档/接口 |
| `404` | `RESOURCE_NOT_FOUND` | 资源不存在 | 记录不存在；**未匹配到任何路由**时同样返回 HTTP 404 + 本码（2026-12-29 代码校准：`NoResourceFoundException` 由全局异常处理器映射） |
| `405` | （处理器字面量 `405`，`ErrorCodes` 未声明常量） | 请求方法不支持 | 对只接受 POST 的路径发 GET 等；响应为 HTTP 405 + 业务码 `405`（2026-12-29 代码校准：`HttpRequestMethodNotSupportedException` 由全局异常处理器映射） |
| `409` | `CONFLICT` | 资源冲突 | 重复创建、唯一约束冲突；内部 callback 相同 `callbackId` 绑定到不一致的调用方、回调类型或业务对象 |
| `413` | `FILE_TOO_LARGE` | **v2.0 新增** 文件过大 | 上传文件超过大小上限（默认 300MB，由服务端配置决定；解析预览上限 20MB） |
| `415` | `FILE_TYPE_NOT_ALLOWED` / 协议级 `415`（处理器字面量） | **v2.0 新增** 文件类型不允许 | 业务侧文件扩展名不在白名单；协议层 `Content-Type` 不被接口接受（如向 multipart 端点发 JSON）返回 HTTP 415 + 业务码 `415`（2026-12-29 代码校准：`HttpMediaTypeNotSupportedException` 由全局异常处理器映射） |
| `422` | `UNPROCESSABLE` | 状态不允许 | 当前状态不允许执行该操作；**文件安全**：MIME/魔数校验失败也返回此码（`FILE_TYPE_MISMATCH`） |
| `429` | `TOO_MANY_REQUESTS` | 请求过于频繁 | 限流触发 |
| `500` | `SYSTEM_ERROR` | 系统异常 | 未分类内部异常 |
| `502` | `BAD_GATEWAY` | 外部依赖异常 | 外部模型、外部系统调用失败 |
| `503` | `SERVICE_UNAVAILABLE` | 服务暂不可用 | 检索底座不可用、任务系统不可用 |

---

## 14.2 业务错误码（已实现）

> ⚠️ 以下模块前缀错误码（KB_xxx / ITEM_xxx / SYNC_xxx 等）为**设计建议**，当前代码中未采用模块前缀体系。
> 代码中实际存在的业务错误码仅两个（↓ 对应 `ErrorCodes.java`）：
> - `MODEL_NOT_FOUND` — 模型不存在
> - `MODEL_CODE_DUPLICATE` — 模型 code 重复
>
> 其余模块前缀错误码（KB_xxx / ITEM_xxx / SYNC_xxx 等）保留供后续落地参考。

### 内部回调字段

| 字段 | 传输位置 | 类型 | 必填 | 规则 |
|---|---|---|---|---|
| `callbackId` | JSON body | string | 是 | 一次逻辑回调的幂等 ID；网络/5xx 重试保持不变；不需要与应用层签名头绑定 |
| `sysid` | 网关请求头 | string | 是 | Python Worker 自身的机器服务身份，由 `service-gw` 校验；不得使用 Java 的 `sysid` 代替，也不得映射为终端用户身份 |
| `sign-server-auth` | 网关请求头 | string | 是 | 网关服务间签名，格式为网关约定的 3 段 `sysId|timestamp|MD5(sysId+timestamp+secret)`；Java 应用层不重复验签 |

同固定内部来源、同回调类型和同 `callbackId` 且请求摘要一致的重试仅返回幂等 2xx；同一幂等键但任务编码、回调类型或请求摘要不一致返回 409。网关服务身份或签名校验失败由网关返回 401。该字段组只适用于 `/internal/rag/tasks/callback` 和 `/internal/rag/eval/callback`，不扩展到普通 HTTP/MCP 接口。

### 已实现的业务错误码

| code (常量) | 说明 | 实现位置 |
|---|---|---|
| `MODEL_NOT_FOUND` | 模型不存在 | `ErrorCodes.MODEL_NOT_FOUND` ✅ |
| `MODEL_CODE_DUPLICATE` | 模型 code 重复 | `ErrorCodes.MODEL_CODE_DUPLICATE` ✅ |

### Worker 受控错误标识

| 标识 | 适用范围 | 处理语义 |
|---|---|---|
| `SOURCE_CONTENT_MISSING` | Worker 重建任务 | `rawText` 与 `objectKey` 均不存在，无法恢复原始内容；标记任务失败、不自动重试、不创建后续分块/向量/索引任务，保留旧版本继续服务。 |


建议按模块分段：

| 前缀 | 模块 |
|---|---|
| `KB_` | 知识库模块 |
| `ITEM_` | 知识对象模块 |
| `FAQ_` | FAQ 模块 |
| `SYNC_` | 数据同步模块 |
| `TASK_` | 任务模块 |
| `SEARCH_` | 检索模块 |
| `ASK_` | 问答模块 |
| `PERM_` | 权限模块 |
| `MCP_` | MCP 模块 |
| `QA_` | **v1.8 新增** AI-to-AI需求对齐通道模块 |
| `MODEL_` | **v1.9 新增** 模型配置模块 |

---

## 14.4 业务错误码示例（设计建议，待后续实现）

### 知识库模块

| code | 说明 |
|---|---|
| `KB_001` | 知识库不存在 |
| `KB_002` | 知识库编码已存在 |
| `KB_003` | 无知识库访问权限 |
| `KB_004` | 无知识库管理权限 |
| `KB_005` | **V1.3 新增** 知识库编码不存在 |

### 知识对象模块

| code | 说明 |
|---|---|
| `ITEM_001` | 知识对象不存在 | 
| `ITEM_002` | 外部对象已存在 |
| `ITEM_003` | 知识对象已删除 |
| `ITEM_004` | 当前状态不允许更新 |

### 数据同步模块

| code | 说明 |
|---|---|
| `SYNC_001` | 数据源不存在 |
| `SYNC_002` | 数据源未启用 |
| `SYNC_003` | 外部拉取失败 |
| `SYNC_004` | 同步对象转换失败 |
| `SYNC_005` | 同步任务创建失败 |

### 任务模块

| code | 说明 |
|---|---|
| `TASK_001` | 任务不存在 |
| `TASK_002` | 任务正在执行中 |
| `TASK_003` | 任务不可重试 |
| `TASK_004` | 任务不可取消 |

### 检索模块

| code | 说明 |
|---|---|
| `SEARCH_001` | 检索参数非法 |
| `SEARCH_002` | 检索范围为空 |
| `SEARCH_003` | 向量检索失败 |
| `SEARCH_004` | 全文检索失败 |
| `SEARCH_005` | 重排失败 |

#### 检索质量指标字段（v1.26，`GET /rag/system/search-quality`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `from` / `to` | string | 统计窗口，ISO-8601；入参格式 `yyyy-MM-dd` |
| `totalSearches` | long | 窗口内查询总数 |
| `zeroResultSearches` | long | 结果数为 0 的查询数 |
| `zeroResultRate` | double | `zeroResultSearches / totalSearches`，[0,1] |
| `noAnswerSearches` | long | `answer_grounding_status=INSUFFICIENT` 的查询数 |
| `noAnswerRate` | double | `noAnswerSearches / totalSearches`，[0,1] |
| `avgLatencyMs` | double | 平均响应耗时（毫秒） |
| `avgTopScore` | double \| null | 平均最高融合分；无分数样本时为 `null` |
| `searchModeDistribution` | Map<String,long> | 按 `search_mode` 分组的查询量 |
| `recallSourceDistribution` | Map<String,long> | 各召回源命中总次数 |
| `recallSourceSampleSize` | long | 召回来源统计的采样条数（上限 2000，非全量） |

**底层 `log_query` 新增列（V1.26.0）**：`top_score`（最高融合分）、`recall_sources`（召回来源 JSON）、`search_mode`（检索模式）、`cache_hit`（是否命中检索缓存）、`zero_result`（零结果标记，冗余以便索引聚合）。

**错误语义**：`from`/`to` 格式非法或起始晚于截止返回参数错误（非 5xx）；聚合失败或 JSON 异常时降级为空指标，不阻断调用方。

#### 检索缓存字段（v1.27，`POST /rag/search`）

对调用方而言 `SearchResponse` 结构**无变化**（不新增响应字段），缓存只影响服务端行为与 `log_query.cache_hit` 的取值。

| 字段/配置 | 类型 | 说明 |
|---|---|---|
| `log_query.cache_hit` | tinyint(1) | `1`=命中检索缓存（`latency_ms` 记为 0），`0`=未命中或未走缓存。由 V1.26.0 新增，v1.27 起才有非 0 取值 |
| `rag.search.cache.enabled` | boolean | 总开关，默认 `false`。关闭时链路与原实现完全一致 |
| `rag.search.cache.ttl-seconds` | long | 缓存 TTL，默认 `300`；取小值使"漏掉的失效"最多错 5 分钟 |
| `rag.search.cache.max-limit` | int | 超过该 `limit` 不缓存，默认 `50` |
| `rag.search.cache.cache-filtered-requests` | boolean | 是否缓存带 `filters`/`exclude`/`sortBy` 的请求，默认 `false` |

**`kb_cache_version` 表（V1.27.0 新增）**

| 列 | 类型 | 说明 |
|---|---|---|
| `scope` | varchar(32) | 版本域：`acl`（权限）或 `content`（内容） |
| `user_id` | bigint | 用户 ID；`content` 域固定 `0` |
| `kb_id` | bigint | 知识库 ID；全局域固定 `0` |
| `version` | bigint | 版本号，只增不减；无记录时视为 `0` |
| `updated_at` | datetime | 最后递增时间 |

唯一键 `uk_cache_version_scope_user_kb(scope, user_id, kb_id)`。递增用 `INSERT ... ON DUPLICATE KEY UPDATE version = version + 1`，单语句原子完成，并发安全。

**语义约束**：
- 版本号只用于**拼装缓存键**，不对外返回，也不代表业务版本（业务版本仍看 `effective_version`）。
- 多 KB 请求的版本号取各 KB 版本之和（只增不减，故组合唯一）。
- 版本号读取失败时取 `-1` 并**放弃缓存**（fail-safe）：宁可少命中，不可错命中。
- 失效不用 `SCAN`+`DEL`：递增后旧键自然不再被命中，由 TTL 回收。

**错误语义**：缓存层任何异常（连接失败、序列化失败）均被吞掉并降级为 bypass，**不影响检索返回值**，不产生错误码。

#### 配额字段（v1.28，`GET /rag/system/quota-usage`）

> 2026-12-29 代码校准：当前存储配额仅保留「团队存储字节」一个维度。早期四维度（团队 KB 数 / 单库文档数 / 单库存储 / 团队日上传次数）、`defaultMode`（`ENFORCE`/`WARN`/`OFF`）以及 `GET /rag/system/quota-policy` 接口在当前 Java 代码中已不存在；`sys_quota_policy` 表仅保留于历史迁移脚本（V1.75.0），无 Java 实体/仓储读取。试用模型额度的 `ENFORCE`/`WARN` 模式属于另一套试用配额能力，不在本节范围内。

| 字段 | 类型 | 说明 |
|---|---|---|
| `teamId` | number | 团队 ID |
| `enabled` | boolean | 配额总开关，配置 `rag.quota.enabled`，默认 `true` |
| `quotaBytes` | long | 团队存储额度（字节）；未单独配置时取默认值 `rag.quota.default-storage-bytes`，默认 10GB（10737418240） |
| `usedBytes` | long \| null | 团队已用存储字节；统计失败时为 `null`（不影响其它维度与上传链路） |

**超限错误语义**：用量 + 本次文件字节超过额度时返回 `429`，`message` 带当前用量与上限，形如 `配额超限：…已达上限（当前 … / 上限 …）`；统计异常按 fail-open 放行，不产生此错误。

| code | 说明 |
|---|---|
| `429` | 团队存储额度超限（统计异常不产生此错误，按 fail-open 放行） |

**未覆盖维度**：单文档大小（由上传入口配置 `rag.upload.max-file-size-mb`，默认 300MB）、单文档 chunk 数（切片在 Python 侧，Java 不掌握）。

#### 生命周期字段（v1.29，能力 3）

**`kb_item` 表新增列**

| 列 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `lifecycle_state` | `VARCHAR(32)` | `'active'` | `active` / `archived` / `pending_purge` |
| `lifecycle_updated_at` | `DATETIME` | `NULL` | 进入当前状态的时间；用于保留期与宽限期判定，**不可用 `updated_at` 代替** |

**`lifecycle_state` 与 `status` 正交**，不可混用：

| 字段 | 语义 | 取值 |
|---|---|---|
| `status` | 数据本身的处理阶段 | `draft` / `active` / `parsing` / `failed` / `deleted` |
| `lifecycle_state` | 治理策略对数据做了什么 | `active` / `archived` / `pending_purge` |

组合示例：`status=active` + `lifecycle_state=archived` = 「数据完好、只是被归档策略移出默认检索范围」。

| `lifecycle_state` | 是否可被默认检索 | 数据与索引 | 能否恢复到 active |
|---|---|---|---|
| `active` | 是 | 完好 | — |
| `archived` | 否（`includeArchived=true` 可召回） | **完好保留** | 是，`POST /rag/items/{id}/restore`，**无需重建索引** |
| `pending_purge` | **否，任何参数都不返回** | 已过保留期，宽限期内仍在 | 是（宽限期内） |

> `pending_purge` 在 `includeArchived=true` 时也不返回：条目已过保留期并在等待物理清理，返回给用户会让「已清理」的承诺落空。

**保留期策略字段（`GET /rag/system/retention-policy`）**

| 字段 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `enabled` | boolean | `false` | 总开关，关闭时不查库不改数据 |
| `archiveEnabled` | boolean | `false` | 自动归档开关（会改变检索可见性） |
| `purgeEnabled` | boolean | `false` | 到期标记 + 物理清理开关（不可逆） |
| `staleThreshold` | double | `0.2` | 归档判定的新鲜度阈值，与检索 `staleness=STALE` 同口径 |
| `archiveAfterStaleDays` | int | `30` | 连续多少天低于阈值才归档 |
| `batchSize` | int | `500` | 单次处理上限 |
| `purgeGraceDays` | int | `7` | 进入 `pending_purge` 后的宽限期（天） |

**执行结果字段（`POST /rag/system/retention-run`）**

| 字段 | 类型 | 说明 |
|---|---|---|
| `scanned` | int | 扫描的候选条目数 |
| `archived` | int | 实际归档数 |
| `pendingPurged` | int | 实际置为待清理数 |
| `purged` | int | 实际物理清理数 |
| `skipped` | int | 跳过数（未配置保留期、状态被并发修改、已有活跃任务） |
| `failed` | int | 失败数 |

**检索请求字段（`POST /rag/search`）**

| 字段 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `includeArchived` | boolean | `false` | `true` 时额外召回 `archived`；`pending_purge` 永不返回；参与缓存键；**仅当 `rag.search.filter-lifecycle-state=true` 时生效** |

**错误语义**：本能力不引入新错误码。归档/恢复接口对「条目不存在」与「已是目标状态」统一返回 `changed=false` 而非报错——重复操作应幂等。归档/清理执行失败只记 warn 日志，不阻断调度器其它任务。

**防误删设计**：到期清理**只作用于显式配置了 `ext_attrs.retentionDays`（且 >0）的知识库**，未配置或配置非正数的一律不动。`getRetentionDays` 对「未配置」返回 `null` 而非 `0`——把「没配」当成「0 天」等于立刻删全库。

#### 门禁判定字段（v1.30，能力 6，`GET /rag/eval/tasks/{id}/gate-verdict`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `blocking` | boolean | **CI 的唯一判定字段**。`true`=阻断，`false`=继续。仅当 `gateStatus=fail` 时为 `true` |
| `gateStatus` | string | `pass` / `report_only` / `fail` / `none`（未配门禁） |
| `taskStatus` | string | 评测任务自身状态。**未结束时 `blocking` 恒为 `false`** |
| `provenanceChecksum` | string | 代码溯源校验和，满足「评测结果可追溯到具体提交」 |
| `gateReport` | string | 门禁报告 JSON |
| `reason` | string | 人类可读判定说明 |

**门禁报告内字段（`gate_report_json`）**

| 字段 | 类型 | 说明 |
|---|---|---|
| `verdict` | string | `pass` / `report_only` / `fail` |
| `blocking` | boolean | `verdict == "fail"` 时为 `true` |
| `reportOnly` | boolean | 本次评估用的是哪种模式（来源为 `kb_eval_gate.report_only` 列） |
| `violationCount` | int | 违例数量 |
| `violations[]` | array | 每个元素含 `metric` / `actual` / `expected` / `type`；`type` 取值 `absolute` / `min_sample` / `relative_regression`；相对退化额外带 `degradation` 与 `maxAllowedDegradation` |

**`reportOnly` 取值来源（v1.30 修正）**：唯一来源是 `kb_eval_gate.report_only` 列，`policy_json` 中的同名键**视为无效**。列值为 `NULL` 时按 `true` 处理——把 `NULL` 当成 blocking 会让存量门禁突然开始阻断发布。

**错误语义**：本能力不引入新 HTTP 错误码。门禁评估异常只记 warn 日志，不阻断评测主链路，也不改变评测任务终态。`gate-verdict` 查询对不存在的任务返回 `RESOURCE_NOT_FOUND`。

**CI 脚本退出码语义**（`scripts/eval-gate.sh`）

| 退出码 | 含义 |
|---|---|
| `0` | 门禁通过 / 仅报告 / 未配门禁 |
| `1` | 门禁未通过（`blocking=true`） |
| `2` | 参数错误、请求失败、等待超时、响应结构异常——**同样视为阻断**（不确定就拦） |

### 问答模块

| code | 说明 |
|---|---|
| `ASK_001` | 问答上下文为空 |
| `ASK_002` | LLM 调用失败 |
| `ASK_003` | 答案生成超时 |

### 权限模块

| code | 说明 |
|---|---|
| `PERM_001` | 无资源访问权限 |
| `PERM_002` | 无资源编辑权限 |
| `PERM_003` | 无资源管理权限 |

### MCP 模块

| code | 说明 |
|---|---|
| `MCP_001` | MCP 调用方未认证 |
| `MCP_002` | MCP 调用方未授权 |
| `MCP_003` | MCP 参数非法 |

### 模型配置模块 **v1.9 新增**

| code | 说明 |
|---|---|
| `MODEL_NOT_FOUND` | 模型不存在或已被禁用 |
| `MODEL_CODE_DUPLICATE` | 模型编码已存在（modelCode 唯一性冲突） |

### AI-to-AI需求对齐通道模块（v1.8 新增）

| code | 说明 |
|---|---|
| `QA_001` | 问题不存在（questionId 无效或已过期） |
| `QA_002` | 问题被安全护栏拒绝（涉及恶意提问或机密信息索取） |
| `QA_003` | 追问不被允许（上一轮回复为最终回复或已达最大追问轮次） |
| `QA_004` | 提交频率超限（超过每小时最大提交次数） |
| `QA_005` | 队列已满（待处理问题超过最大容量） |
| `QA_006` | 调用方系统标识非法（格式不符合规则） |
| `QA_007` | 问题类型不支持（questionType 不在枚举范围内） |

---

## 15. 前端错误处理建议

### 页面提示层面

- `400`：提示参数问题
- `401`：跳登录或提示认证失效
- `403`：提示无权限
- `409`：提示资源冲突
- `422`：提示当前状态不允许操作
- `5xx`：提示系统异常或服务暂不可用

### 页面行为层面

- 查询类错误保留用户输入
- 任务类错误保留当前筛选条件
- 同步类错误需展示失败原因与重试入口

### AI-to-AI对齐通道错误处理建议（v1.8 新增）

- `QA_001`：提示调用方检查 questionId 是否正确，或问题是否已过期（TTL 默认 30 天）
- `QA_002`：提示调用方问题涉及的内容不被允许，引导其修改为合规的 RAG 平台咨询问题
- `QA_003`：提示调用方当前对话已结束，建议新建问题
- `QA_004`：提示调用方降低提交频率，或联系 RAG 平台提升限流配额
- `QA_005`：提示调用方等待队列消化后再提交，或联系 RAG 平台扩展队列容量
- `QA_006`：提示调用方使用合法的系统标识（仅限小写字母、数字、下划线、连字符）
- `QA_007`：提示调用方使用支持的问题类型（见 §13.7）

---

## 16. 联调阶段使用建议

1. 前后端先统一本字典后再开始接口联调
2. 外部系统接入 MCP 时，以本错误码为映射基线
3. 新增字段应先更新本字典，再更新接口文档和代码
4. 新增错误码应避免语义重叠

---

## 17. 结论

进入开发前，仅有接口设计还不够，字段字典与错误码规范也需要先定下来。它的价值不在于”看起来更完整”，而在于能显著减少联调期的反复沟通成本。

**V2.0 更新**：核心业务对象字段字典（§8）已与 Java VO 代码对齐，通用 HTTP 错误码常量（§14.1）已完整落地。模块前缀业务错误码（KB_xxx 等）仍为设计建议，代码中仅 `MODEL_NOT_FOUND` / `MODEL_CODE_DUPLICATE` 两个业务错误码已实装。详见 §18 设计→实现对照表。

设计原则：

**字段名先统一、错误码先收口、页面与外部调用按同一规范处理。**

---

## 18. 设计→实现对照表（V2.0）

| 章节 | 设计内容 | 实现状态 | 代码位置 |
|---|---|---|---|
| §3 通用响应 | `ApiResponse<T>` 格式（code/message/traceId/data） | ✅ 已实现 | `com.airag.common.response.ApiResponse`（2026-12-29 代码校准：无 `timestamp`/`requestId` 字段） |
| §4 分页 | `PageVO<T>`（pageNo/pageSize/total/list） | ✅ 已实现 | `com.airag.common.response.PageVO`（2026-12-29 代码校准：类名为 `PageVO`，非 `PageResponse`；字段为 `pageNo/pageSize/total/list`，无 `records/page/totalPages`） |
| §8.1 知识库 | KnowledgeBaseDetailVO（13字段）、KnowledgeBaseSummaryVO（11字段）、KbConfigVO（17字段） | ✅ 已实现 | `com.airag.domain.kb.vo.*`（2026-12-29 代码校准：KbConfigVO 字段数由 8 更正为 17） |
| §8.2 知识对象 | KnowledgeItemDetailVO（22字段）+ kb_item 表附加字段 | ✅ 已实现 | `com.airag.domain.item.vo.KnowledgeItemDetailVO`（2026-12-29 代码校准：字段数由 17 更正为 22） |
| §8.7.2 模型注册表 | ModelRegistryVO（6模型类型列表，含 multimodal + multimodalEmbedding） | ✅ 已实现 | `com.airag.domain.model.vo.ModelRegistryVO` |
| §9.2 搜索结果 | SearchHitVO（34字段，含 imageUrl） | ✅ 已实现 | `com.airag.domain.search.vo.SearchHitVO`（2026-12-29 代码校准：字段数由 29 更正为 34） |
| §14.1 通用错误码 | 13个HTTP状态码常量（200/400/401/403/404/409/413/415/422/429/500/502/503） | ✅ 已实现 | `com.airag.common.constant.ErrorCodes`（2026-12-29 代码校准：405/415 协议码由全局异常处理器字面量返回，未在 ErrorCodes 声明常量） |
| §14.2 业务错误码 | MODEL_NOT_FOUND / MODEL_CODE_DUPLICATE 两个业务错误码 | ✅ 已实现 | `ErrorCodes.MODEL_NOT_FOUND` / `MODEL_CODE_DUPLICATE` |
| §14.3-14.4 模块前缀 | KB_xxx / ITEM_xxx / SYNC_xxx 等模块前缀错误码体系 | ⏳ 待后续 | 设计建议，代码中未采用 |

文档结束。

