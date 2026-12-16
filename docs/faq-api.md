# FAQ API 接口文档

## 基础信息

- 基础路径: `/rag/faqs`
- 认证方式: SSO Token（Sa-Token Session）
- Content-Type: `application/json`

---

## 1. 创建 FAQ

```
POST /rag/faqs
```

**请求体：**

```json
{
  "kbId": 123456789,
  "productLine": "CES",
  "faqCategory": "功能咨询",
  "question": "如何申请退货？",
  "questionAlias": "怎么退货;退货流程;return goods",
  "answer": "请登录系统后，在订单详情页点击「申请退货」按钮...",
  "answerSteps": "1. 登录系统\n2. 进入订单详情\n3. 点击申请退货\n4. 填写退货原因\n5. 提交审核",
  "sourceType": "manual",
  "sourceUrl": null,
  "visibilityScope": "public",
  "versionNo": "v1.0"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| kbId | Long | ✅ | 所属知识库 ID |
| productLine | String | | 产品线，如 CES/ECP/SMB |
| faqCategory | String | | 分类：功能咨询/故障排查/流程指引/其他 |
| question | String | ✅ | 问题文本 |
| questionAlias | String | | 别名，分号分隔，如 "怎么退货;退货流程" |
| answer | String | ✅ | 答案正文 |
| answerSteps | String | | 操作步骤，换行分隔 |
| sourceType | String | | 来源：manual/feishu/import |
| sourceUrl | String | | 来源 URL |
| visibilityScope | String | | public/private |
| versionNo | String | | 版本号，如 v1.0 |

---

## 2. 查询 FAQ 列表

```
GET /rag/faqs?kbId=123456789&productLine=CES&faqCategory=功能咨询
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
      "productLine": "CES",
      "faqCategory": "功能咨询",
      "question": "如何申请退货？",
      "questionAlias": "怎么退货;退货流程",
      "answer": "请登录系统后...",
      "answerSteps": "1. 登录\n2. 申请",
      "sourceType": "manual",
      "versionNo": "v1.0",
      "status": "active"
    }
  ],
  "traceId": "xxx"
}
```

---

## 3. 查询 FAQ 详情

```
GET /rag/faqs/{faqId}
```

---

## 4. 更新 FAQ

```
PUT /rag/faqs/{faqId}
```

请求体同创建接口（所有字段可选更新）。

---

## 5. 删除 FAQ

```
DELETE /rag/faqs/{faqId}
```

逻辑删除，标记 `is_deleted=1`。

---

## 6. FAQ 检索（对内）

FAQ 检索不单独暴露接口，集成在 `/rag/search` 检索主链路中：

```
POST /rag/search
{
  "query": "退货流程",
  "kbIds": [123456789]
}
```

检索顺序：
1. FAQ 精确匹配（question / questionAlias）
2. FAQ 语义匹配（向量召回）
3. 普通文档语义匹配

命中 FAQ 的结果会在 `SearchHitVO` 中标记 `sourceType=faq`。
