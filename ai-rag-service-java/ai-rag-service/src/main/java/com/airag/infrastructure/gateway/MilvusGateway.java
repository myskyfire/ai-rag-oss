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
import com.airag.infrastructure.gateway.config.MilvusProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Milvus 向量检索网关（REST API v2，无新 SDK 依赖）。
 *
 * <p>与 {@link QdrantGateway} 同为 {@link VectorStore} 端口实现，二选一注入：
 * {@code rag.vector-store.type=qdrant}（默认）用 Qdrant，{@code =milvus} 用本类。
 * 写入侧由 Python 的 MilvusClient 落库，字段布局对齐：主键 chunk_id、向量字段 vector、
 * 其余 payload 存动态字段；检索读同一集合。</p>
 */
@Component
@ConditionalOnProperty(name = "rag.vector-store.type", havingValue = "milvus")
public class MilvusGateway implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusGateway.class);

    private final MilvusProperties props;
    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public MilvusGateway(MilvusProperties props,
                         @Autowired(required = false) ModelDomainService modelDomainService,
                         @Autowired(required = false) ApiKeyResolver apiKeyResolver) {
        this.props = props;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
        log.info("[Milvus] 就绪 url={} collection={} metric={}", props.getUrl(), props.getCollection(), props.getMetricType());
    }

    @Override
    public List<SearchHitVO> vectorSearch(String query, List<Long> kbIds, List<String> itemIds, int topK,
                                           Map<String, Object> filters, Map<String, Object> exclude,
                                           String embeddingModel) {
        if (!props.isEnabled() || query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        // 模型、端点、密钥全部来自知识库所选 embedding 模型对应的 kb_model 记录，不再回退配置文件
        ModelVO modelVO = requireEmbeddingModel(embeddingModel);
        List<Float> vector = embed(query, modelVO.getModelCode(), modelVO.getApiUrl(), resolveEmbeddingApiKey(modelVO));
        if (vector == null || vector.isEmpty()) {
            log.warn("[Milvus] 查询向量化失败（请检查模型 {} 的端点与密钥配置），跳过向量召回", modelVO.getModelCode());
            return Collections.emptyList();
        }
        return search(vector, kbIds, itemIds, topK, filters, exclude);
    }

    // ---- embedding（只认知识库所选模型对应的 kb_model 记录，无配置兜底） ----

    private ModelVO requireEmbeddingModel(String modelCode) {
        if (modelCode == null || modelCode.isBlank()) {
            throw new IllegalStateException("向量检索缺少知识库 Embedding 模型配置，请先在知识库配置页选择已启用的 Embedding 模型");
        }
        if (modelDomainService == null) {
            throw new IllegalStateException("模型注册服务不可用，无法解析 Embedding 模型: " + modelCode);
        }
        ModelVO modelVO = findEmbeddingModel(modelCode);
        if (modelVO == null) {
            throw new IllegalStateException("Embedding 模型不存在或已停用: " + modelCode + "，请到模型管理页检查配置");
        }
        if (modelVO.getApiUrl() == null || modelVO.getApiUrl().isBlank()) {
            throw new IllegalStateException("Embedding 模型 " + modelCode + " 未配置 API 地址（apiUrl），请到模型管理页补齐");
        }
        return modelVO;
    }

    private ModelVO findEmbeddingModel(String modelCode) {
        if (modelDomainService != null && modelCode != null && !modelCode.isBlank()) {
            try {
                return modelDomainService.listByType("embedding").stream()
                        .filter(m -> modelCode.equals(m.getModelCode()))
                        .findFirst().orElse(null);
            } catch (Exception e) {
                log.warn("[Milvus] 获取 kb_model embedding 模型记录失败: model={} err={}", modelCode, e.getMessage());
            }
        }
        return null;
    }

    private String resolveEmbeddingApiKey(ModelVO modelVO) {
        if (modelVO != null && apiKeyResolver != null && modelVO.getApiKeyRef() != null && !modelVO.getApiKeyRef().isBlank()) {
            String resolved = apiKeyResolver.resolve(modelVO.getApiKeyRef());
            if (resolved != null && !resolved.isBlank()) {
                return resolved;
            }
        }
        return "";
    }

    private List<Float> embed(String text, String model, String apiUrl, String apiKey) {
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", model);
            body.put("input", Collections.singletonList(text));
            HttpRequest request = HttpRequest.post(apiUrl)
                    .contentType(ContentType.JSON.toString())
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(props.getTimeoutMs());
            if (apiKey != null && !apiKey.isBlank()) {
                request.header("Authorization", "Bearer " + apiKey);
            }
            try (HttpResponse resp = request.execute()) {
                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("[Milvus] Embedding 非 2xx: status={}", resp.getStatus());
                    return null;
                }
                JSONArray data = JSONUtil.parseObj(resp.body()).getJSONArray("data");
                if (data == null || data.isEmpty()) return null;
                JSONArray emb = data.getJSONObject(0).getJSONArray("embedding");
                if (emb == null) return null;
                List<Float> vector = new ArrayList<>(emb.size());
                for (int i = 0; i < emb.size(); i++) vector.add(emb.getFloat(i));
                return vector;
            }
        } catch (Exception e) {
            log.warn("[Milvus] Embedding 异常: {}", e.getMessage());
            return null;
        }
    }

    // ---- Milvus REST v2 search ----

    private List<SearchHitVO> search(List<Float> vector, List<Long> kbIds, List<String> itemIds,
                                      int topK, Map<String, Object> filters, Map<String, Object> exclude) {
        String url = props.getUrl().replaceAll("/+$", "") + "/v2/vectordb/entities/search";
        try {
            List<String> clauses = new ArrayList<>();
            if (kbIds != null && !kbIds.isEmpty()) {
                clauses.add("kb_id in [" + inList(kbIds.stream().map(String::valueOf).toList()) + "]");
            }
            if (itemIds != null && !itemIds.isEmpty()) {
                clauses.add("item_id in [" + inList(itemIds) + "]");
            }
            // 版本隔离：排除历史版本，与 Qdrant must_not 语义一致
            clauses.add("is_effective != 0");
            appendFilterExpressions(filters, clauses, false);
            appendFilterExpressions(exclude, clauses, true);

            Map<String, Object> body = new HashMap<>();
            body.put("collectionName", props.getCollection());
            body.put("data", List.of(vector));
            body.put("annsField", "vector");
            body.put("filter", String.join(" and ", clauses));
            body.put("limit", topK);
            body.put("outputFields", List.of(
                    "chunk_id", "item_id", "kb_id", "title", "item_title", "chunk_text", "chunk_type",
                    "chunk_no", "section_title", "knowledge_type", "source_type", "source_url", "source_ref",
                    "image_url", "image_object_key", "source_page", "version_no", "total_chunks_in_doc"));

            HttpRequest postReq = HttpRequest.post(url)
                    .contentType(ContentType.JSON.toString())
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(props.getTimeoutMs());
            addApiKeyHeader(postReq);
            try (HttpResponse resp = postReq.execute()) {
                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("[Milvus] 非 2xx: status={} body={}", resp.getStatus(), resp.body());
                    return Collections.emptyList();
                }
                JSONObject json = JSONUtil.parseObj(resp.body());
                if (json.getInt("code", -1) != 0) {
                    log.warn("[Milvus] 检索返回错误: {}", json.getStr("message"));
                    return Collections.emptyList();
                }
                JSONArray results = json.getJSONObject("data").getJSONArray("data");
                if (results == null || results.isEmpty()) return Collections.emptyList();
                List<SearchHitVO> hits = new ArrayList<>(results.size());
                for (int i = 0; i < results.size(); i++) {
                    JSONObject row = results.getJSONObject(i);
                    SearchHitVO hit = new SearchHitVO();
                    hit.setItemId(row.getStr("item_id"));
                    hit.setChunkId(row.getStr("chunk_id"));
                    hit.setKbId(row.getStr("kb_id"));
                    hit.setTitle(row.getStr("title"));
                    hit.setSnippet(row.getStr("chunk_text"));
                    hit.setSnippetLength(hit.getSnippet() != null ? hit.getSnippet().length() : 0);
                    hit.setScore(row.getDouble("distance", row.getDouble("score", 0d)));
                    hit.setChunkType(row.getStr("chunk_type"));
                    hit.setSectionTitle(row.getStr("section_title"));
                    hit.setItemTitle(row.getStr("item_title"));
                    hit.setSourceType(row.getStr("source_type"));
                    hit.setSourceUrl(row.getStr("source_url"));
                    hit.setSourceRef(row.getStr("source_ref"));
                    hit.setKnowledgeType(row.getStr("knowledge_type"));
                    Integer total = row.getInt("total_chunks_in_doc");
                    if (total != null) hit.setTotalChunksInDoc(total);
                    Integer chunkNo = row.getInt("chunk_no");
                    if (chunkNo != null) hit.setChunkNo(chunkNo);
                    hit.setImageUrl(row.getStr("image_url"));
                    hit.setImageObjectKey(row.getStr("image_object_key"));
                    Integer page = row.getInt("source_page");
                    if (page != null) hit.setSourcePage(page);
                    Integer version = row.getInt("version_no");
                    if (version != null) hit.setVersionNo(version);
                    hits.add(hit);
                }
                return hits;
            }
        } catch (Exception e) {
            log.warn("[Milvus] 搜索异常: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private void addApiKeyHeader(HttpRequest req) {
        if (props.getApiKey() != null && !props.getApiKey().isBlank()) {
            req.header("Authorization", "Bearer " + props.getApiKey());
        }
    }

    private String inList(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(values.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append("\"");
        }
        return sb.toString();
    }

    /** 把业务过滤 Map 翻译成 Milvus 布尔表达式；negate=true 时取反（exclude）。 */
    private void appendFilterExpressions(Map<String, Object> map, List<String> clauses, boolean negate) {
        if (map == null || map.isEmpty()) return;
        String prefix = negate ? "not (" : "(";
        String suffix = ")";
        if (map.get("knowledgeTypes") instanceof List<?> types) {
            clauses.add(prefix + "knowledge_type in [" + inList(types.stream().map(String::valueOf).toList()) + "]" + suffix);
        }
        if (map.get("tags") instanceof List<?> tags) {
            clauses.add(prefix + "tags in [" + inList(tags.stream().map(String::valueOf).toList()) + "]" + suffix);
        }
        if (map.containsKey("status") && map.get("status") != null) {
            clauses.add(prefix + "status == \"" + esc(String.valueOf(map.get("status"))) + "\"" + suffix);
        }
        if (map.containsKey("parentId") && map.get("parentId") != null) {
            long pid = map.get("parentId") instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(map.get("parentId")));
            clauses.add(prefix + "parent_id == " + pid + suffix);
        }
        if (map.get("extAttrs") instanceof Map<?, ?> ext) {
            for (Map.Entry<?, ?> e : ext.entrySet()) {
                if (e.getValue() == null) continue;
                String field = "ext_attrs." + e.getKey();
                if (e.getValue() instanceof List<?> vals) {
                    clauses.add(prefix + field + " in [" + inList(vals.stream().map(String::valueOf).toList()) + "]" + suffix);
                } else if (e.getValue() instanceof Number num) {
                    clauses.add(prefix + field + " == " + num + suffix);
                } else {
                    clauses.add(prefix + field + " == \"" + esc(String.valueOf(e.getValue())) + "\"" + suffix);
                }
            }
        }
    }

    private String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
