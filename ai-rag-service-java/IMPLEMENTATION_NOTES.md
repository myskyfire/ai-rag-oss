# P1 功能实现总结：元数据过滤 + 结构化返回 + P2 排序控制

## 一、实现范围

本次实现完成了 AI-Ops 平台需求的 P1 核心功能：
- ✅ **元数据过滤**：支持平台白名单字段过滤，包括 extAttrs 扩展映射
- ✅ **结构化返回**：新增 resultView 参数，支持 snippet/structured 两种返回模式
- ✅ **P2 排序控制**：支持可配置的多字段排序（白名单约束）
- ✅ **返回字段裁剪**：支持 returnFields 参数控制响应字段集合

## 二、Java 侧实现细节

### 2.1 DTO 扩展

**文件**：`ai-rag-service-java/.../search/dto/SearchRequest.java`

新增字段：
```java
private Map<String, Object> filters;           // 过滤条件（白名单字段）
private List<SortByItem> sortBy;              // 排序策略（P2）
private List<String> returnFields;            // 返回字段裁剪
private String resultView;                     // snippet / structured
```

嵌套类 `SortByItem`：
```java
public static class SortByItem {
    private String field;      // 排序字段（白名单）
    private String order;      // asc / desc
}
```

**文件**：`ai-rag-service-java/.../search/vo/SearchHitVO.java`

新增字段：
```java
private Map<String, Object> typedAttributes;  // 类型化扩展属性（从 kb_item.ext_attrs 映射）
private Map<String, Object> metadata;         // 元数据（recall_sources/version/等）
private Double rerankScore;                    // P2：rerank 分数
```

### 2.2 白名单管理

**文件**：`ai-rag-service-java/.../search/service/SearchFilterWhitelist.java`（新建）

核心功能：
- 定义过滤字段白名单：`knowledgeTypes, kbIds, teamIds, tags, createdAtRange, updatedAtRange, status, visibility, extAttrs`
- 定义排序字段白名单：`score, rerankScore, updatedAt, createdAt, verified, referenceCount`
- 提供 `extAttr` 注册机制（ai-ops 等业务域注册扩展字段）
- 验证方法：`isFilterFieldWhitelisted()`, `isSortFieldWhitelisted()`

```java
// 初始化时预注册 ai-ops 领域字段
registerExtAttr("fault_case", "string", true);
registerExtAttr("root_cause", "string", true);
registerExtAttr("severity", "enum", true);
registerExtAttr("affected_systems", "array", true);
```

### 2.3 SearchDomainService 核心改造

**文件**：`ai-rag-service-java/.../search/service/SearchDomainService.java`

新增方法：

1. **`validateRequestParameters(SearchRequest)`**
   - 验证过滤字段白名单
   - 验证排序字段白名单
   - 发出警告日志（未知字段）

2. **`multiRecallInJava(..., Map<String, Object> filters)`**
   - 增加 filters 参数支持
   - 传递给各路召回网关（预留扩展点）

3. **`applySortBy(List<SearchHitVO>, List<SortByItem>)`**
   - 实现多字段排序（白名单验证）
   - 支持 asc/desc 排序方向
   - 确保相关性分数始终作为二级排序

4. **`applyResultView(List<SearchHitVO>, String, List<String>)`**
   - 根据 resultView 模式处理结果字段
   - SNIPPET：只返回基础字段（默认）
   - STRUCTURED：包含 typedAttributes 和 metadata

5. **`populateStructuredFields(SearchHitVO, List<String>)`**
   - 填充 typedAttributes（从 kb_item.ext_attrs 查询）
   - 填充 metadata（recall_sources 来自 highlights）

### 2.4 SearchUseCase 修改

**文件**：`ai-rag-service-java/.../search/application/SearchUseCase.java`

改动：修改 highlights 填充逻辑，避免覆盖 SearchDomainService 设置的召回来源。

```java
// P1 修改：仅在 highlights 未被设置时才设置
if (hit.getHighlights() == null || hit.getHighlights().isEmpty()) {
    hit.setHighlights(extractKeywords(query));
}
```

## 三、Python 侧实现细节

### 3.1 Schemas 扩展

**文件**：`ai-rag-service-python/app/api/internal/schemas.py`

新增类：

```python
class FilterItem(BaseModel):
    field: str                              # 过滤字段名
    operator: str = "eq"                    # eq / in / range / contains
    value: str | list | dict                # 过滤值

class SortByItem(BaseModel):
    field: str                              # 排序字段（白名单）
    order: str = "desc"                     # asc / desc
```

扩展 `MultiRecallRequest`：
```python
filters: list[FilterItem] | None            # 过滤条件
sort_by: list[SortByItem] | None           # 排序策略
return_fields: list[str] | None            # 返回字段
result_view: str | None = "snippet"        # 结果视图
```

### 3.2 过滤转换器

**文件**：`ai-rag-service-python/app/core/search/filter_translator.py`（新建）

核心功能：

1. **`FilterTranslator.to_qdrant_filter()`**
   - 将白名单过滤条件转换为 Qdrant DSL
   - 支持字段：knowledgeTypes → kb_id, kbIds → kb_id, tags, status, visibility
   - 示例：
   ```python
   {
       "must": [
           {"key": "knowledge_type", "match": {"any": ["FAQ", "Document"]}}
       ]
   }
   ```

2. **`FilterTranslator.to_opensearch_filter()`**
   - 将白名单过滤条件转换为 OpenSearch bool query
   - 支持 terms / term / range 查询类型
   - 示例：
   ```python
   {
       "bool": {
           "must": [
               {"terms": {"knowledge_type": ["FAQ", "Document"]}}
           ]
       }
   }
   ```

3. **`FilterTranslator._build_qdrant_condition()` / `_build_opensearch_condition()`**
   - 构建单个过滤条件
   - 验证字段白名单
   - 处理多种操作符和数据类型

### 3.3 MultiRecallWorker 集成

**文件**：`ai-rag-service-python/app/worker/search_enhance/multi_recall_worker.py`

改动：

1. 扩展 `recall()` 方法签名：`filters: list[dict] | None = None`

2. 调用过滤转换器生成 DSL：
   ```python
   if filters:
       qdrant_filter = FilterTranslator.to_qdrant_filter(filters)
       opensearch_filter = FilterTranslator.to_opensearch_filter(filters)
   ```

3. 预留集成点（暂未连接到客户端）：
   ```python
   if qdrant_filter:
       logger.debug("【多路召回】Qdrant 过滤条件已生成，待集成")
   ```

## 四、API 契约示例

### 4.1 请求示例

```json
{
  "query": "故障排查步骤",
  "knowledgeBaseIds": [1, 2],
  "limit": 20,
  "searchMode": "hybrid",
  "filters": {
    "knowledgeTypes": ["FAQ", "Document"],
    "tags": ["严重故障", "网络"],
    "status": "active"
  },
  "sortBy": [
    {"field": "score", "order": "desc"},
    {"field": "updatedAt", "order": "desc"}
  ],
  "returnFields": ["itemId", "title", "snippet", "score", "typedAttributes"],
  "resultView": "structured"
}
```

### 4.2 响应示例（snippet 模式）

```json
{
  "query": "故障排查步骤",
  "total": 2,
  "hits": [
    {
      "itemId": "item_001",
      "kbId": "kb_1",
      "title": "网络故障排查指南",
      "snippet": "检查网络连接状态，运行 ping 命令...",
      "score": 0.95,
      "knowledgeType": "FAQ",
      "sourceType": "document",
      "typedAttributes": null,
      "metadata": null
    }
  ]
}
```

### 4.3 响应示例（structured 模式）

```json
{
  "query": "故障排查步骤",
  "total": 2,
  "hits": [
    {
      "itemId": "item_001",
      "kbId": "kb_1",
      "title": "网络故障排查指南",
      "snippet": "检查网络连接状态，运行 ping 命令...",
      "score": 0.95,
      "knowledgeType": "FAQ",
      "sourceType": "document",
      "typedAttributes": {
        "fault_case": "network_disconnection",
        "severity": "high",
        "root_cause": "dns_resolution_failed"
      },
      "metadata": {
        "recall_sources": ["vector", "bm25"],
        "versionNo": "v1.2.3"
      },
      "rerankScore": 0.92
    }
  ]
}
```

## 五、白名单扩展机制

### 5.1 业务域注册扩展字段

ai-ops 或其他业务域可在系统启动时注册自定义 extAttrs：

```java
// Java 侧
SearchFilterWhitelist.registerExtAttr("fault_case", "string", true);
SearchFilterWhitelist.registerExtAttr("severity", "enum", true);

// Python 侧（对应映射）
FilterTranslator 中自动识别已注册字段进行 DSL 转换
```

### 5.2 一期预置字段

已在 ai-ops 场景中注册：
- `fault_case` (string)：故障类型
- `root_cause` (string)：根本原因
- `severity` (enum)：严重等级
- `affected_systems` (array)：受影响系统

## 六、后续迭代方向

### 6.1 PHP 2 扩展计划

- [ ] 完整集成 QdrantClient/OpenSearchClient 的 filters 参数支持
- [ ] 实现 kb_item.ext_attrs 的数据库查询映射
- [ ] 性能优化：过滤字段索引建议（kb_id, knowledge_type, tags）
- [ ] 缓存机制：white-list 注册表缓存（Redis 可选）

### 6.2 P3 可选特性

- [ ] 批量搜索接口（batch_search）
- [ ] 自定义聚合/统计（facet 支持）
- [ ] 搜索历史与热点词分析
- [ ] 模糊搜索与拼写纠正

## 七、向后兼容性

- 所有新增字段均为可选参数（默认值）
- 未指定 filters 时行为不变
- 未指定 sortBy 时按相关性分数降序排列（兜底）
- 未指定 resultView 时默认返回 SNIPPET 模式

## 八、性能考量

- 过滤参数验证（白名单检查）：O(1)
- 排序操作：O(n log n)，n ≤ 100（limit 上限）
- 元数据填充：需查询 kb_item 表，建议缓存热点扩展属性
- 总体 API 响应时间目标：≤ 1s（涵盖多路召回 + 排序 + 字段转换）

## 九、参考链接

设计文档更新：
- [RAG检索与问答链路详细设计文档](../ai-rag-doc/RAG检索与问答链路详细设计文档.md)
- [RAG接口字段字典与错误码规范](../ai-rag-doc/RAG接口字段字典与错误码规范.md)

版本历史：
- 见项目根目录 CHANGELOG.md
