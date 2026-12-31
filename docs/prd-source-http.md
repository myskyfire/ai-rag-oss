# 结构化 PRD 来源 HTTP 接入说明

## 1. 适用场景

本文档面向需要将自身数据库/API 中的 PRD 数据同步至 RAG 的系统开发人员。

接入方完成以下两件事即可：

1. 从业务数据库或 API 查询数据，组装为本文定义的 PRD JSON；
2. 通过一个 HTTP 请求发布到已授权的 RAG 知识库。

RAG 服务端负责：

- 校验调用方身份和知识库发布授权；
- 校验并规范化 PRD JSON；
- 将 PRD 拆分为知识条目并异步入库、分块和索引；
- 生成声明式实体和关系并同步至图数据库；
- 在正文异步处理完成后自动补建实体与正文 Chunk 的锚点。

接入方**不得**直接访问 RAG MySQL、Neo4j、Qdrant、OpenSearch、MinIO 或 Python `/internal/**` 接口。

---

## 2. 接入前准备

### 2.1 RAG 管理员需要完成的配置

接入方无需修改 RAG 配置文件，也无需重启 RAG 服务。RAG 管理员在独立授权页面或管理员接口中新增一条发布授权。

独立管理页面：

```text
http://localhost:8080/upstream/grants
```

授权记录必须包含：

| 字段 | 示例 | 说明 |
|---|---|---|
| `systemId` | `ai-cr-manage-service` | 接入系统标识，必须已加入跨系统白名单。 |
| `sourceType` | `prd` | 来源类型。当前 PRD 模板固定为 `prd`。 |
| `kbCode` | `test-prd-import` | 目标知识库编码，全局唯一。 |
| `templateId` | `points-prd-json` | 当前内置 PRD 模板。 |
| `templateVersion` | `1` | 模板精确版本。 |
| `inputFormat` | `application/json` | 输入格式。 |
| `sourceNamespace` | `points-prd` | 声明式图来源命名空间。 |
| `sourceRefPrefix` | `prd:` | 可选来源标识前缀约束；留空表示不限制。 |
| `enabled` | `true` | 仅启用记录可发布。 |

> 跨系统 `systemId` 白名单属于服务准入配置，变更后需要部署/重启；知识库发布授权属于数据库运行时数据，新增、启停、撤销均即时生效，无需重启。

### 2.2 接入方需要获得的参数

接入方只需要向 RAG 管理员确认：

- `systemId`；
- 目标 `kbCode`；
- `sourceRef` 允许的前缀；
- 当前模板固定参数：`sourceType=prd`、`templateId=points-prd-json`、`templateVersion=1`、`inputFormat=application/json`。

---

## 3. 发布接口

```http
POST /rag/upstream/kbs/{kbCode}/structured-sources/publish
```

生产服务地址：

```text
http://localhost:8080/rag/upstream/kbs/{kbCode}/structured-sources/publish
```

> 后端服务间调用必须使用 `service-gw`，不能使用前端 `web-gw`。

### 3.1 路径参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---:|---|
| `kbCode` | string | 是 | 目标知识库编码。必须与管理员授予该系统的授权记录精确匹配。 |

### 3.2 请求头

| Header | 必填 | 示例 | 说明 |
|---|---:|---|---|
| `Authorization` | 是 | `Bearer sk-rag-xxxxxxxx` | 跨系统只接受两类凭证：① `sk-rag-` 前缀团队级 API Key；② HS256 JWT 服务 Token（`POST /rag/auth/service-token/exchange` 换取，含 systemId/externalUserId/internalUserId 声明，验签 + 白名单）。旧三段式简单 Token 及其兼容代码/配置已彻底移除，不再接受。 |
| `Idempotency-Key` | 是 | `1d0ad07f-3ec4-45b5-a88b-f52a1e81186a` | 1–128 字符。建议每次业务发布生成新的 UUID。 |
| `Content-Type` | 是 | `application/json` | 请求编码。 |
| `X-Trace-Id` | 否 | `prd-sync-20260820-001` | 建议传入，便于联调和日志排查。 |

### 3.3 请求体

```json
{
  "sourceType": "prd",
  "sourceRef": "prd:20260820-001",
  "templateId": "points-prd-json",
  "templateVersion": "1",
  "inputFormat": "application/json",
  "content": {
    "userStories": [],
    "features": [],
    "systemPages": [],
    "fields": [],
    "acceptanceCriteria": []
  }
}
```

| 字段 | 类型 | 必填 | 规则 |
|---|---|---:|---|
| `sourceType` | string | 是 | 当前固定 `prd`。 |
| `sourceRef` | string | 是 | 上游稳定的业务来源标识，1–512 字符；必须满足该授权记录的 `sourceRefPrefix`。同一 PRD 的重复发布应保持该值稳定。 |
| `templateId` | string | 是 | 当前固定 `points-prd-json`。 |
| `templateVersion` | string | 是 | 当前固定 `1`。 |
| `inputFormat` | string | 是 | 当前固定 `application/json`。 |
| `content` | object | 是 | PRD JSON，完整字段说明见下一节。 |

### 3.4 幂等规则

`Idempotency-Key` 是一次 HTTP 发布请求的幂等键：

- **同一个 key + 同样内容**：不重复写入，返回首次保存的结果，响应 `replayed=true`；
- **同一个 key + 不同内容**：返回 HTTP `409`；
- **同一个 key 仍在处理中**：返回 HTTP `409`；
- 同一份 PRD 的后续版本发布：应保留稳定 `sourceRef`，但换一个新的 `Idempotency-Key`。

---

## 4. content：PRD JSON 契约

### 4.1 顶层字段

| 字段 | 类型 | 是否生成实体/关系 | 说明 |
|---|---|---|---|
| `userStories` | array | 是 | 用户故事。 |
| `features` | array | 是 | 功能点。 |
| `systemPages` | array | 是 | 系统页面。 |
| `pages` | array | 是 | `systemPages` 的兼容别名。可与 `systemPages` 同时传，服务端按 `pageId` 去重合并。 |
| `fields` | array | 是 | 数据字段。未显式关联时为图孤儿节点。 |
| `acceptanceCriteria` | array | 是 | 验收标准；对象形式可显式关联故事/功能。 |
| `stateMachine` | object | 是 | 可选状态机；传 `relatedFeatureIds`/`relatedPageIds` 时生成关系。 |
| `businessFlow` | object | 否 | 业务流程补充，进入“PRD 补充说明”正文。 |
| `dependencySummary` | array | 否 | 依赖系统补充，进入“PRD 补充说明”正文。 |
| `nonFunctional` | object | 否 | 非功能需求补充，进入“PRD 补充说明”正文。 |
| `riskNotes` | array | 否 | 风险说明补充，进入“PRD 补充说明”正文。 |
| `publishedDocument` | object | 否 | 兼容接收上游已生成的 Markdown 成品；当前不另行入库，避免与结构化实体正文重复索引。 |

未知顶层字段、字段类型不正确、引用不存在的实体 ID 都会返回 `400`，且不会创建正文任务或图关系。

### 4.2 用户故事 `userStories[]`

```json
{
  "storyId": "story-1",
  "role": "渠道用户",
  "action": "首次进入积分系统自动开通积分账户",
  "benefit": "无需单独注册即可获得积分账户",
  "description": "完整业务描述",
  "prerequisiteIds": ["story-0"],
  "prerequisiteNotes": ["依赖账户已开通"],
  "pageIds": ["page-1"],
  "systemPageIds": ["page-1"]
}
```

| 字段 | 必填 | 说明 |
|---|---:|---|
| `storyId` | 是 | 全局唯一、非空业务 ID。 |
| `role` / `action` / `benefit` / `description` | 是 | 非空文本，写入故事正文。 |
| `prerequisiteIds` | 否 | 已存在的 `storyId` 数组，生成 `dependsOn` 及反向 `requiredBy` 关系。 |
| `prerequisiteNotes` | 否 | 前置依赖备注，只写入正文，不额外生成关系。 |
| `pageIds` / `systemPageIds` | 否 | 页面 ID 数组。可同时提供；服务端优先采用 `systemPageIds`，生成 `mappedTo` 关系。 |

### 4.3 功能点 `features[]`

```json
{
  "featureId": "feature-1",
  "name": "积分账户管理",
  "priority": "P0",
  "description": "功能完整描述",
  "prerequisiteIds": [],
  "prerequisiteNotes": [],
  "pageIds": ["page-1"]
}
```

`featureId`、`name`、`priority`、`description` 必填。其余字段与用户故事相同，但 `prerequisiteIds` 必须引用已有 `featureId`。

### 4.4 页面 `systemPages[]` / `pages[]`

```json
{
  "pageId": "page-1",
  "pageName": "积分首页",
  "pageFunction": "展示积分余额与入口",
  "remarks": "渠道用户积分体系总入口",
  "featureIds": ["feature-1"],
  "storyIds": ["story-1"]
}
```

`pageId` 和 `pageName`（或兼容字段 `name`）、`pageFunction`（或兼容字段 `function`）必填。`featureIds` 和 `storyIds` 中的引用必须存在。

### 4.5 字段 `fields[]`

```json
{
  "name": "userId",
  "displayName": "用户ID",
  "type": "string",
  "required": true,
  "validation": "战友系统用户中心唯一标识",
  "maxLength": 64
}
```

`name`、`displayName`、`type`/`dataType`、`required` 必填。当前 PRD 契约没有字段归属（例如 `relatedFeatureIds`）定义，因此字段实体会入库、可检索，但在声明图中默认是孤儿节点。

### 4.6 验收标准 `acceptanceCriteria[]`

纯字符串写法：

```json
"任务中心仅展示已发布且未过期的任务"
```

如果需要在图谱中关联故事/功能，请用对象形式：

```json
{
  "text": "任务中心仅展示已发布且未过期的任务",
  "relatedFeatureIds": ["feature-2"],
  "relatedStoryIds": ["story-2"]
}
```

对象形式会生成 `constrainedBy` 双向关系。字符串形式只会生成验收实体，不会生成关系。

### 4.7 状态机 `stateMachine`

```json
{
  "stateMachineId": "order-sm",
  "name": "兑换订单状态机",
  "mermaidCode": "stateDiagram-v2\n  [*] --> PENDING",
  "transitions": [
    { "from": "PENDING", "to": "SHIPPED", "event": "发货" }
  ],
  "relatedFeatureIds": ["feature-6"],
  "relatedPageIds": ["page-9"]
}
```

- `stateMachineId` 缺省时服务端使用 `state-machine-1`；
- `name` 缺省时使用“状态机”；
- `relatedFeatureIds` 生成 `owns` / `ownedBy` 关系；
- `relatedPageIds` 生成双向 `mappedTo` 关系；
- `transitions[]` 允许 `from`、`to`、`event` 和可选 boolean `pointsRefund`。

### 4.8 补充字段

```json
{
  "businessFlow": {
    "mainFlow": ["用户进入系统", "领取任务"],
    "altFlows": ["人工审核后发放"],
    "exceptionFlows": ["积分不足时拒绝兑换"]
  },
  "dependencySummary": ["用户中心", "消息通知服务"],
  "nonFunctional": {
    "concurrency": "支持万人级并发",
    "performance": "任务列表 P95 小于 500ms",
    "retention": "流水永久留存",
    "security": "全链路 HTTPS"
  },
  "riskNotes": ["防刷积分", "库存并发一致性"]
}
```

补充字段存在时，服务端额外创建一个固定 `externalId=prd-overview`、`externalType=prdDoc` 的「PRD 补充说明」正文实体。该实体用于检索，不生成任何图关系，因此在图谱中显示为孤儿节点是预期行为。

---

## 5. 关系生成规则与孤儿节点说明

服务端只基于**显式 ID 引用**生成声明式关系，绝不从名称、关键词或正文语义猜测关系。

| 输入显式引用 | 生成关系 |
|---|---|
| story/feature `prerequisiteIds` | `dependsOn` + 反向 `requiredBy` |
| story/feature `pageIds` / `systemPageIds` | 双向 `mappedTo` |
| page `featureIds` / `storyIds` | 双向 `mappedTo` |
| acceptance 对象 `relatedFeatureIds` / `relatedStoryIds` | 双向 `constrainedBy` |
| stateMachine `relatedFeatureIds` | `owns` + `ownedBy` |
| stateMachine `relatedPageIds` | 双向 `mappedTo` |

以下孤儿节点是**预期现象，不是解析错误**：

- `fields[]`：当前契约未定义字段到功能/页面的显式引用；
- 字符串形式的 `acceptanceCriteria[]`：没有声明约束对象；
- 没有 `relatedFeatureIds` / `relatedPageIds` 的 `stateMachine`；
- `prd-overview`：补充说明正文，设计上不参与图关系。

需要建立图关系时，请在上游 JSON 中补齐对应的显式 ID 引用。

---

## 6. 调用示例

### 6.1 curl

```bash
curl -X POST \
  "http://localhost:8080/rag/upstream/kbs/test-prd-import/structured-sources/publish" \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -H "Idempotency-Key: 1d0ad07f-3ec4-45b5-a88b-f52a1e81186a" \
  -H "X-Trace-Id: prd-sync-20260820-001" \
  --data-binary @publish-prd.json
```

建议将完整请求体保存为 `publish-prd.json`，不要把大型 JSON 直接拼进 shell 字符串，避免转义问题。

### 6.2 `publish-prd.json` 最小示例

```json
{
  "sourceType": "prd",
  "sourceRef": "prd:20260820-001",
  "templateId": "points-prd-json",
  "templateVersion": "1",
  "inputFormat": "application/json",
  "content": {
    "userStories": [
      {
        "storyId": "story-1",
        "role": "用户",
        "action": "领取任务",
        "benefit": "获得积分",
        "description": "用户领取任务后完成任务并获得积分",
        "prerequisiteIds": [],
        "pageIds": ["page-1"]
      }
    ],
    "features": [
      {
        "featureId": "feature-1",
        "name": "任务中心",
        "priority": "P0",
        "description": "展示与领取任务",
        "prerequisiteIds": [],
        "pageIds": ["page-1"]
      }
    ],
    "systemPages": [
      {
        "pageId": "page-1",
        "pageName": "任务中心",
        "pageFunction": "展示可领取任务",
        "featureIds": ["feature-1"],
        "storyIds": ["story-1"]
      }
    ],
    "fields": [],
    "acceptanceCriteria": [
      {
        "text": "仅展示可领取任务",
        "relatedFeatureIds": ["feature-1"],
        "relatedStoryIds": ["story-1"]
      }
    ]
  }
}
```

---

## 7. 响应与状态解释

成功响应示例：

```json
{
  "code": "200",
  "message": "success",
  "traceId": "...",
  "data": {
    "publicationId": 1,
    "publicationStatus": "partial",
    "bodyStatus": "accepted",
    "relationshipStatus": "synced",
    "anchorStatus": "pending",
    "entityCount": 72,
    "replayed": false,
    "items": [
      {
        "externalId": "story-1",
        "externalType": "story",
        "sourceRef": "ai-cr-manage-service:kb-test-prd-import:points-prd:prd:20260820-001:story-1",
        "itemId": "...",
        "task": { "taskCode": "...", "taskStatus": "pending" }
      }
    ],
    "relationshipReport": {
      "accepted": true,
      "entity_count": 72,
      "relation_count": 86,
      "anchored_entities": 0,
      "unanchored_entities": 72
    }
  }
}
```

| 字段 | 含义 |
|---|---|
| `publicationStatus=partial` | 常见的初始成功状态：正文仍异步索引或锚点仍待补建。不是失败。 |
| `bodyStatus=accepted` | 正文条目及异步任务已成功受理。 |
| `relationshipStatus=synced` | 声明式实体和关系已成功同步至图数据库。 |
| `anchorStatus=pending` | 等待正文 Chunk 异步生成后，后台补建实体到 Chunk 的锚点。 |
| `replayed=true` | 同一 `Idempotency-Key` 和同内容的重试，未重复创建条目。 |

---

## 8. 常见错误排查

| HTTP / code | 典型原因 | 处理方式 |
|---|---|---|
| `401` | Bearer Token 格式错误或会话未认证。 | 检查 `Authorization: Bearer {systemId}:{externalUserId}:0`。 |
| `403` | systemId 不在跨系统白名单，或授权表无匹配/未启用记录。 | 联系 RAG 管理员检查 `/upstream/grants` 的授权记录和系统白名单。 |
| `400` | content 字段不在白名单、引用 ID 不存在或字段类型错误。 | 按第 4 节检查 JSON 结构和所有 ID 引用。 |
| `409` | 同一个 `Idempotency-Key` 被不同内容复用，或同 key 请求仍在处理。 | 每次新发布换一个 UUID；重试同一请求才复用同一 key。 |
| `503` | 图服务或异步处理服务暂不可用。 | 保留 `X-Trace-Id`，稍后重试或联系 RAG 管理员。 |

---

## 9. 接入验收清单

- [ ] RAG 管理员已将 systemId 加入跨系统白名单。
- [ ] RAG 管理员已在 `/upstream/grants` 为系统、目标 kbCode 和模板建立启用授权。
- [ ] 接入方使用 `service-gw`，非 `web-gw`。
- [ ] 接入方每个新发布请求生成新的 `Idempotency-Key`。
- [ ] `sourceRef` 稳定且符合授权记录的前缀约束。
- [ ] 发布响应为 HTTP 200 / `code=200`，且 `bodyStatus=accepted`、`relationshipStatus=synced`。
- [ ] 异步完成后，在目标知识库确认实体正文可检索、图谱可查看。
