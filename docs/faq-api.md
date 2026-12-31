# FAQ API 接口文档

## 基础信息

- 基础路径: `/ai-rag-service-java/rag/faqs`（控制器前缀 `/rag`，FAQ 子路径 `/faqs`）
- 认证方式: SSO Token（Sa-Token Session）
- Content-Type: `application/json`

---

## 1. 创建 FAQ

```
POST /ai-rag-service-java/rag/faqs
```

**请求体：**

```json
{
  "kbId": 123456789,
  "productLine": "CES",
  "faqCategory": "功能咨询",
  "question": "如何申请退货？",
  "questionAlias": "怎么退货;退货流程;return goods",
  "negativeQuestions": "不支持退货;退货例外",
  "answer": "请登录系统后，在订单详情页点击「申请退货」按钮...",
  "answerSteps": "1. 登录系统\n2. 进入订单详情\n3. 点击申请退货\n4. 填写退货原因\n5. 提交审核",
  "sourceType": "manual",
  "sourceUrl": null,
  "sourceDocKey": null,
  "visibilityScope": "public",
  "reviewStatus": "in_review",
  "effectiveFrom": null,
  "effectiveTo": null
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| kbId | Long | ✅ | 所属知识库 ID |
| itemId | Long | | 关联知识对象 ID |
| productLine | String | | 产品线，如 CES/ECP/SMB |
| faqCategory | String | | 分类：功能咨询/故障排查/流程指引/其他 |
| question | String | ✅ | 问题文本 |
| questionAlias | String | | 别名，分号分隔，如 "怎么退货;退货流程" |
| negativeQuestions | String | | 反例问，分号分隔；命中则剔除该条目 |
| answer | String | ✅ | 答案正文 |
| answerSteps | String | | 操作步骤，换行分隔 |
| sourceType | String | | 来源：manual/feishu/import 等 |
| sourceUrl | String | | 来源 URL |
| sourceDocKey | String | | 来源文档稳定键（文件/版本/条款回链） |
| visibilityScope | String | | public/private |
| reviewStatus | String | | 审核态：`in_review`/`published`/`draft`；旧值 `approved`/`pending`/`rejected` 入参兼容，空值默认 `published` |
| effectiveFrom | String | | 生效起始时间（ISO datetime，NULL=无限制） |
| effectiveTo | String | | 生效结束时间（ISO datetime，NULL=无限制） |

> 2026-12-29 代码校准：创建/更新请求体不接收 `versionNo`（仅随记录持久化）。

---

## 2. 查询 FAQ 列表

```
GET /ai-rag-service-java/rag/faqs?kbId=123456789&productLine=CES&faqCategory=功能咨询
```

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| kbId | Long | | 按知识库筛选，不传则返回全部 |
| productLine | String | | 按产品线筛选，如 CES/ECP/SMB |
| faqCategory | String | | 按分类筛选：功能咨询/故障排查/流程指引/其他 |

三个参数均可选，组合使用。前端按 productLine → faqCategory 两级分组展示。

**响应：**

```json
{
  "code": "200",
  "data": [
    {
      "id": 1,
      "kbId": 123456789,
      "itemId": null,
      "productLine": "CES",
      "faqCategory": "功能咨询",
      "question": "如何申请退货？",
      "questionAlias": "怎么退货;退货流程",
      "negativeQuestions": "不支持退货",
      "answer": "请登录系统后...",
      "answerSteps": "1. 登录\n2. 申请",
      "sourceType": "manual",
      "sourceDocKey": null,
      "visibilityScope": "public",
      "reviewStatus": "published",
      "status": "active",
      "effectiveFrom": null,
      "effectiveTo": null,
      "versionNo": "v1.0"
    }
  ],
  "traceId": "xxx"
}
```

---

## 3. 查询 FAQ 详情

```
GET /ai-rag-service-java/rag/faqs/{faqId}
```

---

## 4. 更新 FAQ

```
PUT /ai-rag-service-java/rag/faqs/{faqId}
```

请求体同创建接口（所有字段可选更新；`questionAlias`/`negativeQuestions` 为分号字符串；`reviewStatus`/`effectiveFrom`/`effectiveTo`/`negativeQuestions` 可更新；`versionNo` 不可通过接口更新）。

---

## 5. 删除 FAQ

```
DELETE /ai-rag-service-java/rag/faqs/{faqId}
```

逻辑删除：标记 `is_deleted=1`，同时把 `status` 置为 `deleted`。

---

## 6. FAQ 检索（对内）

FAQ 检索不单独暴露接口，集成在 `/rag/search` 检索主链路中：

```
POST /ai-rag-service-java/rag/search
{
  "query": "退货流程",
  "knowledgeBaseIds": [123456789]
}
```

**检索机制（2026-12-29 代码校准）：**
1. FAQ 精确/包含匹配：`FaqMatchService` 直接查 `kb_faq` 表，按 `question`（标准问）/ `questionAlias`（相似问）做精确或包含匹配，反例问命中即剔除；不走向量召回。
2. 普通文档语义检索：向量 / BM25 / 标题 / 实体多路召回 + Rerank。
3. FAQ 命中条目并入同一知识库上下文并前置；达到 KB 配置的 `faqPriorityThreshold` 阈值时直接返回 FAQ 标准答案（`answerSource=faq_direct`，跳过 LLM）。

> 当前**没有 FAQ 语义向量召回通路**，也没有独立的 FAQ 向量索引；检索参数中 `filters.knowledgeTypes` 可按知识类型过滤。

命中 FAQ 的结果在 `SearchHitVO` 中标记 `chunkType=faq`、`sourceType=faq`（`chunkId="faq-"+id`，标题前缀 "FAQ："）。

---

## 7. 其他 FAQ 相关端点（2026-12-29 代码校准）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/ai-rag-service-java/rag/faqs/suggest-negatives` | AI 生成反例问候选（仅返回候选，确认后才写入；无 LLM/异常返回 `status=unavailable`） |
| POST | `/ai-rag-service-java/rag/faqs/suggest-aliases` | AI 生成相似问候选（仅返回候选） |
| POST | `/ai-rag-service-java/rag/faqs/batch-import` | 批量导入 FAQ（请求体为 `CreateFaqRequest` 数组；导入默认 `reviewStatus=in_review`、`sourceType=import`） |
| GET | `/ai-rag-service-java/rag/faq-review/pending` | 待审 FAQ 分页列表（参数 `teamId`/`kbId`/`keyword`/`pageNo`/`pageSize`） |
| POST | `/ai-rag-service-java/rag/faq-review/{faqId}/approve` | 审批通过（`in_review` → `published`） |
| POST | `/ai-rag-service-java/rag/faq-review/{faqId}/reject` | 审批驳回（`in_review` → `draft`，需填写意见） |
| GET | `/ai-rag-service-java/rag/faq-review/{faqId}/history` | FAQ 审批历史 |
