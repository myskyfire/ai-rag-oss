package com.airag.infrastructure.gateway;

import cn.hutool.http.ContentType;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.search.port.VectorStore;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.gateway.config.QdrantProperties;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Qdrant 向量检索 + Embedding 查询网关。
 * Java 直查 Qdrant REST API，不走 Python。
 *
 * <p>设计依据：{@code RAG索引与检索底座配置设计文档.md}、{@code RAG参数中心与实验配置平台设计文档.md}</p>
 */
@Component
@ConditionalOnProperty(name = "rag.vector-store.type", havingValue = "qdrant", matchIfMissing = true)
public class QdrantGateway implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(QdrantGateway.class);

    private final QdrantProperties props;
    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;

    // embedding 配置（不单独建 Properties，直接注入）
    @Value("${rag.embedding.api-url:}")
    private String embeddingApiUrl;

    @Value("${rag.embedding.api-key:}")
    private String embeddingApiKey;

    @Value("${rag.embedding.model:text-embedding-v4}")
    private String embeddingModel;

    public QdrantGateway(QdrantProperties props,
                         @Autowired(required = false) ModelDomainService modelDomainService,
                         @Autowired(required = false) ApiKeyResolver apiKeyResolver) {
        this.props = props;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    @PostConstruct
    public void init() {
        if (!props.isEnabled()) {
            log.info("[Qdrant] 开关关闭，跳过初始化");
            return;
        }
        log.info("[Qdrant] 就绪 url={} collection={} dim={} embeddingUrl={} model={}",
                props.getUrl(), props.getCollection(), props.getVectorSize(),
                embeddingApiUrl, embeddingModel);
        ensureCollection();
    }

    /**
     * 确保 Qdrant collection 存在，不存在则自动创建。
     */
    private void ensureCollection() {
        String collectionUrl = props.getUrl().replaceAll("/+$", "")
                + "/collections/" + props.getCollection();
        try {
            // 先检查 collection 是否存在
            HttpRequest getReq = HttpRequest.get(collectionUrl).timeout(props.getTimeoutMs());
            addApiKeyHeader(getReq);
            try (HttpResponse resp = getReq.execute()) {
                if (resp.getStatus() == 200) {
                    log.info("[Qdrant] collection 已存在: {}", props.getCollection());
                    return;
                }
                // 区分"真不存在"和"服务端异常"
                if (resp.getStatus() == 404) {
                    log.info("[Qdrant] collection 不存在，即将自动创建: {} dim={}", props.getCollection(), props.getVectorSize());
                } else {
                    log.warn("[Qdrant] GET collection 返回非预期状态: status={} body={}", resp.getStatus(), resp.body());
                    if (resp.getStatus() >= 500) {
                        log.error("[Qdrant] 服务端异常，跳过 collection 自动创建（需人工排查 Qdrant 服务状态）");
                        return;
                    }
                }
            }
            // 不存在则创建（仅在 GET 返回 404 或可重试的非 5xx 时才走到这里）
            log.info("[Qdrant] collection 不存在，自动创建: {} dim={}", props.getCollection(), props.getVectorSize());
            Map<String, Object> createBody = new HashMap<>();
            Map<String, Object> vectors = new HashMap<>();
            vectors.put("size", props.getVectorSize());
            vectors.put("distance", "Cosine");
            createBody.put("vectors", vectors);
            HttpRequest putReq = HttpRequest.put(collectionUrl)
                    .contentType(ContentType.JSON.toString())
                    .body(JSONUtil.toJsonStr(createBody))
                    .timeout(props.getTimeoutMs());
            addApiKeyHeader(putReq);
            try (HttpResponse resp = putReq.execute()) {
                if (resp.getStatus() >= 200 && resp.getStatus() < 300) {
                    log.info("[Qdrant] collection 创建成功: {}", props.getCollection());
                } else {
                    log.warn("[Qdrant] collection 创建失败: status={} body={}", resp.getStatus(), resp.body());
                }
            }
        } catch (Exception e) {
            log.warn("[Qdrant] collection 初始化异常: {}", e.getMessage());
        }
    }

    /**
     * 添加 Qdrant API Key 认证头。
     *
     * @param request HTTP 请求对象
     */
    private void addApiKeyHeader(HttpRequest request) {
        if (props.getApiKey() != null && !props.getApiKey().isBlank()) {
            request.header("Authorization", "Bearer " + props.getApiKey());
        }
    }

    /**
     * 向量语义检索（{@link VectorStore} 端口实现）。
     *
     * @param query          查询文本
     * @param kbIds          限定知识库 ID 列表（可为 null）
     * @param itemIds        限定知识对象 ID 列表（可为 null）
     * @param topK           最大返回数
     * @param filters        正向过滤条件（业务白名单字段，可为 null）
     * @param exclude        排除过滤条件（业务白名单字段，可为 null）
     * @param embeddingModel 知识库级 embedding 模型（优先使用，为 null 时回退全局配置）
     * @return 向量召回结果
     */
    @Override
    public List<SearchHitVO> vectorSearch(String query, List<Long> kbIds, List<String> itemIds, int topK,
                                           Map<String, Object> filters, Map<String, Object> exclude,
                                           String embeddingModel) {
        if (!props.isEnabled() || query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        // 将中立的业务过滤条件翻译为 Qdrant DSL（must/must_not）
        Map<String, Object> qdrantFilter = buildQdrantFilter(filters, exclude);
        // 1. 调用 embedding API（优先使用知识库配置的模型）
        String model = embeddingModel != null && !embeddingModel.isBlank()
                ? embeddingModel : this.embeddingModel;
        // 解析 embedding API URL / Key：优先 kb_model 中的配置，回退 @Value 默认
        String resolvedApiUrl = resolveEmbeddingApiUrl(model);
        String resolvedApiKey = resolveEmbeddingApiKey(model);
        List<Float> vector = embed(query, model, resolvedApiUrl, resolvedApiKey);
        if (vector == null || vector.isEmpty()) {
            log.warn("[Qdrant] 查询向量化失败，跳过向量召回");
            return Collections.emptyList();
        }
        // 2. 调用 Qdrant search API
        return searchPoints(vector, kbIds, itemIds, topK, qdrantFilter);
    }

    /**
     * 按 modelCode 从 kb_model 查找 embedding 模型记录。
     */
    private ModelVO findEmbeddingModel(String modelCode) {
        if (modelDomainService != null && modelCode != null && !modelCode.isBlank()) {
            try {
                return modelDomainService.listByType("embedding").stream()
                    .filter(m -> modelCode.equals(m.getModelCode()))
                    .findFirst().orElse(null);
            } catch (Exception e) {
                log.debug("[Embedding] 获取 kb_model 模型记录失败，回退默认配置", e);
            }
        }
        return null;
    }

    /**
     * 解析 embedding API URL：优先 kb_model 中该模型的 apiUrl，回退 @Value 配置。
     */
    private String resolveEmbeddingApiUrl(String modelCode) {
        ModelVO modelVO = findEmbeddingModel(modelCode);
        if (modelVO != null && modelVO.getApiUrl() != null && !modelVO.getApiUrl().isBlank()) {
            log.info("[Embedding] 使用 kb_model apiUrl: model={}", modelCode);
            return modelVO.getApiUrl();
        }
        return embeddingApiUrl;
    }

    /**
     * 解析 embedding API Key：优先从 kb_model 中该模型的 apiKeyRef 解密，回退 @Value 配置。
     *
     * <p>修复点：此前 embedding 查询 URL 从 kb_model 解析，但 Key 始终用全局 @Value，
     * 当密钥只配置在模型管理页（写 kb_model.api_key_ref）时，查询请求会带空 Key 导致 401。
     */
    private String resolveEmbeddingApiKey(String modelCode) {
        ModelVO modelVO = findEmbeddingModel(modelCode);
        if (modelVO != null && apiKeyResolver != null && modelVO.getApiKeyRef() != null
                && !modelVO.getApiKeyRef().isBlank()) {
            String resolved = apiKeyResolver.resolve(modelVO.getApiKeyRef());
            if (resolved != null && !resolved.isBlank()) {
                log.info("[Embedding] 使用 kb_model apiKey: model={}", modelCode);
                return resolved;
            }
        }
        return embeddingApiKey;
    }

    // ---- embedding ----

    /**
     * 单条查询向量化（OpenAI 兼容 API）。
     */
    private List<Float> embed(String text) {
        String apiUrl = resolveEmbeddingApiUrl(embeddingModel);
        String apiKey = resolveEmbeddingApiKey(embeddingModel);
        return embed(text, embeddingModel, apiUrl, apiKey);
    }

    /**
     * 单条查询向量化（指定模型，使用模型对应的 apiUrl/apiKey）。
     */
    private List<Float> embed(String text, String model) {
        String apiUrl = resolveEmbeddingApiUrl(model);
        String apiKey = resolveEmbeddingApiKey(model);
        return embed(text, model, apiUrl, apiKey);
    }

    /**
     * 单条查询向量化（指定模型、API URL 与 API Key）。
     */
    private List<Float> embed(String text, String model, String apiUrl, String apiKey) {
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", model != null && !model.isBlank() ? model : embeddingModel);
            body.put("input", Collections.singletonList(text));

            String resolvedUrl = apiUrl != null && !apiUrl.isBlank() ? apiUrl : embeddingApiUrl;
            String resolvedKey = apiKey != null && !apiKey.isBlank() ? apiKey : embeddingApiKey;
            try (HttpResponse resp = HttpRequest.post(resolvedUrl)
                    .contentType(ContentType.JSON.toString())
                    .header("Authorization", "Bearer " + resolvedKey)
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(props.getTimeoutMs())
                    .execute()) {

                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("[Embedding] 非 2xx: status={} body={}", resp.getStatus(), resp.body());
                    return null;
                }
                JSONObject json = JSONUtil.parseObj(resp.body());
                JSONArray data = json.getJSONArray("data");
                if (data == null || data.isEmpty()) {
                    log.warn("[Embedding] 返回空 data");
                    return null;
                }
                JSONArray emb = data.getJSONObject(0).getJSONArray("embedding");
                if (emb == null) {
                    log.warn("[Embedding] 返回无 embedding 字段");
                    return null;
                }
                List<Float> vector = new ArrayList<>(emb.size());
                for (int i = 0; i < emb.size(); i++) {
                    vector.add(emb.getFloat(i));
                }
                return vector;
            }
        } catch (Exception e) {
            log.warn("[Embedding] 调用异常: {}", e.getMessage());
            return null;
        }
    }

    // ---- Qdrant REST ----

    /**
     * 调用 Qdrant /points/search。
     * P1 新增：支持额外的过滤条件 DSL。
     */
    private List<SearchHitVO> searchPoints(List<Float> vector, List<Long> kbIds, int topK) {
        return searchPoints(vector, kbIds, null, topK, null);
    }

    /**
     * 调用 Qdrant /points/search（含过滤条件）。
     *
     * @param vector  查询向量
     * @param kbIds   知识库 ID 列表
     * @param topK    返回数量限制
     * @param filters 额外的过滤条件 DSL（已转换为 Qdrant 格式，可为 null）
     */
    private List<SearchHitVO> searchPoints(List<Float> vector, List<Long> kbIds, List<String> itemIds,
                                            int topK, Map<String, Object> filters) {
        String url = props.getUrl().replaceAll("/+$", "")
                + "/collections/" + props.getCollection() + "/points/search";
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("vector", vector);
            body.put("limit", topK);
            body.put("with_payload", true);
            body.put("with_vector", false);

            // 构建合并的过滤条件
            Map<String, Object> combinedFilter = new HashMap<>();
            List<Map<String, Object>> must = new ArrayList<>();

            // 1. kb_id 过滤（始终添加）
            if (kbIds != null && !kbIds.isEmpty()) {
                Map<String, Object> clause = new HashMap<>();
                clause.put("key", "kb_id");
                Map<String, Object> match = new HashMap<>();
                if (kbIds.size() == 1) {
                    match.put("value", String.valueOf(kbIds.get(0)));
                } else {
                    match.put("any", kbIds.stream().map(String::valueOf).toArray(String[]::new));
                }
                clause.put("match", match);
                must.add(clause);
            }

            // 2. item_id 过滤（限定文档检索时添加）
            if (itemIds != null && !itemIds.isEmpty()) {
                Map<String, Object> clause = new HashMap<>();
                clause.put("key", "item_id");
                Map<String, Object> match = new HashMap<>();
                if (itemIds.size() == 1) {
                    match.put("value", itemIds.get(0));
                } else {
                    match.put("any", itemIds);
                }
                clause.put("match", match);
                must.add(clause);
            }

            // 3. 合并额外的过滤条件（若存在）
            if (filters != null && filters.containsKey("must")) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> extraMust = (List<Map<String, Object>>) filters.get("must");
                if (extraMust != null) {
                    must.addAll(extraMust);
                }
            }

            // 多版本隔离：排除历史版本（is_effective=0）。
            // 用 must_not == 0 而非 must == 1，是为了兼容存量点——存量点没有该字段，
            // 不会被「匹配 0」命中，因而不会被排除，升级前后行为一致。
            Map<String, Object> effectiveExclude = new HashMap<>();
            effectiveExclude.put("key", "is_effective");
            effectiveExclude.put("match", Map.of("value", 0));
            List<Map<String, Object>> mustNot = new ArrayList<>();
            mustNot.add(effectiveExclude);
            combinedFilter.put("must_not", mustNot);
            if (!must.isEmpty()) {
                combinedFilter.put("must", must);
            }
            // must_not 始终存在，filter 必须设置
            body.put("filter", combinedFilter);

            HttpRequest postReq = HttpRequest.post(url)
                    .contentType(ContentType.JSON.toString())
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(props.getTimeoutMs());
            addApiKeyHeader(postReq);
            try (HttpResponse resp = postReq.execute()) {

                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("[Qdrant] 非 2xx: status={} body={}", resp.getStatus(), resp.body());
                    return Collections.emptyList();
                }
                JSONObject json = JSONUtil.parseObj(resp.body());
                JSONArray results = json.getJSONArray("result");
                if (results == null || results.isEmpty()) {
                    return Collections.emptyList();
                }
                List<SearchHitVO> hits = new ArrayList<>(results.size());
                for (int i = 0; i < results.size(); i++) {
                    JSONObject point = results.getJSONObject(i);
                    double score = point.getDouble("score", 0d);
                    JSONObject payload = point.getJSONObject("payload");
                    if (payload == null) continue;
                    SearchHitVO hit = new SearchHitVO();
                    hit.setItemId(payload.getStr("item_id", point.getStr("id")));
                    hit.setChunkId(payload.getStr("chunk_id", point.getStr("id")));
                    hit.setKbId(payload.getStr("kb_id"));
                    hit.setTitle(payload.getStr("title"));
                    hit.setSnippet(payload.getStr("chunk_text"));
                    hit.setSnippetLength(hit.getSnippet() != null ? hit.getSnippet().length() : 0);
                    hit.setScore(score);
                    hit.setChunkType(payload.getStr("chunk_type"));
                    hit.setSectionTitle(payload.getStr("section_title"));
                    hit.setItemTitle(payload.getStr("item_title"));
                    hit.setSourceType(payload.getStr("source_type"));
                    hit.setSourceUrl(payload.getStr("source_url"));
                    hit.setSourceRef(payload.getStr("source_ref"));
                    hit.setKnowledgeType(payload.getStr("knowledge_type"));
                    Integer totalChunks = payload.getInt("total_chunks_in_doc");
                    if (totalChunks != null) hit.setTotalChunksInDoc(totalChunks);
                    Integer chunkNo = payload.getInt("chunk_no");
                    if (chunkNo != null) hit.setChunkNo(chunkNo);
                    hit.setImageUrl(payload.getStr("image_url"));
                    hit.setImageObjectKey(payload.getStr("image_object_key"));
                    Integer srcPage = payload.getInt("source_page");
                    if (srcPage != null) hit.setSourcePage(srcPage);
                    Integer versionNo = payload.getInt("version_no");
                    if (versionNo != null) hit.setVersionNo(versionNo);
                    hits.add(hit);
                }
                return hits;
            }
        } catch (Exception e) {
            log.warn("[Qdrant] 搜索异常: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    // ---- 过滤条件翻译（由 SearchDomainService 下沉，语义零改动） ----

    /**
     * 合并 filters(must) 和 exclude(must_not) 为 Qdrant DSL。
     */
    private Map<String, Object> buildQdrantFilter(Map<String, Object> filters, Map<String, Object> exclude) {
        List<Map<String, Object>> must = translateToQdrantClauses(filters);
        List<Map<String, Object>> mustNot = translateToQdrantClauses(exclude);

        // 无任何过滤条件，返回 null 让调用方不附加额外 filter
        if (must.isEmpty() && mustNot.isEmpty()) {
            return null;
        }

        Map<String, Object> qdrantFilter = new HashMap<>();
        if (!must.isEmpty()) {
            qdrantFilter.put("must", must);
        }
        if (!mustNot.isEmpty()) {
            qdrantFilter.put("must_not", mustNot);
        }
        return qdrantFilter;
    }

    /**
     * 将过滤条件 Map 翻译为 Qdrant must/must_not 子句列表。
     */
    private List<Map<String, Object>> translateToQdrantClauses(Map<String, Object> filterMap) {
        List<Map<String, Object>> clauses = new ArrayList<>();
        if (filterMap == null || filterMap.isEmpty()) {
            return clauses;
        }
        if (filterMap.containsKey("knowledgeTypes")) {
            Object value = filterMap.get("knowledgeTypes");
            if (value instanceof List) {
                clauses.add(Map.of("key", "knowledge_type", "match", Map.of("any", value)));
            }
        }
        if (filterMap.containsKey("tags")) {
            Object value = filterMap.get("tags");
            if (value instanceof List) {
                clauses.add(Map.of("key", "tags", "match", Map.of("any", value)));
            }
        }
        if (filterMap.containsKey("status")) {
            clauses.add(Map.of("key", "status", "match", Map.of("value", filterMap.get("status"))));
        }
        if (filterMap.containsKey("parentId")) {
            Object value = filterMap.get("parentId");
            Long parentId = value instanceof Number ? ((Number) value).longValue()
                    : (value != null ? Long.parseLong(String.valueOf(value)) : null);
            clauses.add(Map.of("key", "parent_id", "match", Map.of("value", parentId)));
        }
        // P1 新增：extAttrs 过滤（标准治理字段透传）
        if (filterMap.containsKey("extAttrs")) {
            Object extAttrsValue = filterMap.get("extAttrs");
            if (extAttrsValue instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> extAttrsMap = (Map<String, Object>) extAttrsValue;
                clauses.addAll(translateExtAttrsToQdrantClauses(extAttrsMap));
            }
        }
        return clauses;
    }

    /**
     * 将 extAttrs 子字段翻译为 Qdrant payload 过滤子句。
     * ext_attrs 在 Qdrant payload 中以独立字段存储（如 ext_attrs.severity），
     * 支持等值匹配和 in 列表匹配。
     */
    private List<Map<String, Object>> translateExtAttrsToQdrantClauses(Map<String, Object> extAttrsMap) {
        List<Map<String, Object>> clauses = new ArrayList<>();
        for (Map.Entry<String, Object> entry : extAttrsMap.entrySet()) {
            Object value = entry.getValue();
            // 跳过 null 值：versionStatus、page 等治理字段在真实数据中可能为空
            if (value == null) {
                continue;
            }
            String fieldKey = "ext_attrs." + entry.getKey();
            if (value instanceof List) {
                clauses.add(Map.of("key", fieldKey, "match", Map.of("any", value)));
            } else {
                clauses.add(Map.of("key", fieldKey, "match", Map.of("value", value)));
            }
        }
        return clauses;
    }

    /**
     * 将过滤条件转换为 Qdrant DSL 格式（仅 must 子句）。
     */
    private Map<String, Object> translateToQdrantFilter(Map<String, Object> filters) {
        List<Map<String, Object>> must = translateToQdrantClauses(filters);
        if (!must.isEmpty()) {
            return Map.of("must", must);
        }
        return null;
    }

}
