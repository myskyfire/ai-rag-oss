package com.airag.infrastructure.gateway;

import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.port.LexicalStore;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.config.OpenSearchProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.http.HttpHost;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.nio.client.HttpAsyncClientBuilder;
import org.apache.http.impl.nio.reactor.IOReactorConfig;
import org.opensearch.action.search.SearchResponse;
import org.opensearch.client.RequestOptions;
import org.opensearch.client.RestClient;
import org.opensearch.client.RestClientBuilder;
import org.opensearch.client.RestHighLevelClient;
import org.opensearch.common.unit.TimeValue;
import org.opensearch.index.query.BoolQueryBuilder;
import org.opensearch.index.query.QueryBuilders;
import org.opensearch.search.SearchHit;
import org.opensearch.search.builder.SearchSourceBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * OpenSearch 关键词检索 + FAQ 检索网关，是领域层 {@link LexicalStore} 端口的默认实现。
 * 若 rag.opensearch.enabled=false 或连接失败，自动降级返回空列表。
 *
 * <p>设计依据：{@code RAG索引与检索底座配置设计文档.md}、{@code RAG检索与问答链路详细设计文档.md}、</p>
 * <p>{@code 核心能力保证金与取舍方案（对标WeKnora已有能力）.md} §A1（词法检索端口抽象）</p>
 */
@Component
public class OpenSearchGateway implements LexicalStore {

    private static final Logger log = LoggerFactory.getLogger(OpenSearchGateway.class);

    /**
     * 构造关键词查询：直接对文本字段做 match，分词交给 ES 侧 analyzer。
     *
     * <p>装了 IK 插件的索引在 mapping 中定义了 ik_max_word 建索引、ik_smart 查询，
     * 中文按词级切分、召回精度高；未装 IK 的索引退回 standard（单字切分），仍可召回。
     * 查询侧不再做 jieba 预分词，避免与索引侧 analyzer 重复分词导致错配。</p>
     */
    private static BoolQueryBuilder buildKeywordQuery(String query, String field) {
        return QueryBuilders.boolQuery()
                .should(QueryBuilders.matchQuery(field, query).boost(1.0f))
                .minimumShouldMatch(1);
    }

    // ---- 索引字段常量，与 Python 侧保持同步 ----
    public static final String FIELD_ITEM_ID = "item_id";
    public static final String FIELD_CHUNK_ID = "chunk_id";
    public static final String FIELD_TITLE = "title";
    public static final String FIELD_CHUNK_TEXT = "chunk_text";
    public static final String FIELD_KB_ID = "kb_id";
    public static final String FIELD_CHUNK_TYPE = "chunk_type";
    public static final String FIELD_SOURCE_TYPE = "source_type";
    public static final String FIELD_SOURCE_URL = "source_url";
    public static final String FIELD_SOURCE_REF = "source_ref";
    public static final String FIELD_CHUNK_NO = "chunk_no";
    /** 多版本生效标记：检索排除 is_effective=0 的历史版本 */
    public static final String FIELD_IS_EFFECTIVE = "is_effective";
    public static final String FIELD_VERSION_NO = "version_no";

    /**
     * 多版本隔离：给查询追加 must_not(is_effective=0)，只召回生效版本。
     * 用 must_not==0 而非 must==1 是为了兼容存量文档——存量无该字段，
     * 不会被 term 0 命中，也就不会被排除。
     */
    private static BoolQueryBuilder excludeIneffectiveVersions(BoolQueryBuilder bool) {
        return bool.mustNot(QueryBuilders.termQuery(FIELD_IS_EFFECTIVE, 0));
    }

    // 索引常量
    public static final String FIELD_TAGS = "tags";

    private final String chunkIndex;
    private final OpenSearchProperties props;
    private RestHighLevelClient client;

    public OpenSearchGateway(OpenSearchProperties props) {
        this.props = props;
        this.chunkIndex = props.getChunkIndex();
    }

    @PostConstruct
    public void init() {
        if (!props.isEnabled()) {
            log.info("[OpenSearch] 开关关闭，跳过客户端初始化");
            return;
        }
        try {
            // 基础节点
            RestClientBuilder builder = RestClient.builder(
                    new HttpHost(props.getHost(), props.getPort(), props.isUseSsl() ? "https" : "http"));

            // 配置IO线程池，优化并发连接
            IOReactorConfig ioConfig = IOReactorConfig.custom()
                    .setIoThreadCount(props.getIoThreadCount())
                    .setConnectTimeout(props.getHttpConnectTimeoutMs())
                    .setSoTimeout(props.getHttpSocketTimeoutMs())
                    .build();

            builder.setHttpClientConfigCallback((HttpAsyncClientBuilder httpClientBuilder) -> {
                httpClientBuilder.setDefaultIOReactorConfig(ioConfig);
                // 完善账号密码双重非空校验
                String username = props.getUsername();
                String password = props.getPassword();
                if (username != null && !username.isBlank() && password != null && !password.isBlank()) {
                    BasicCredentialsProvider credsProv = new BasicCredentialsProvider();
                    credsProv.setCredentials(AuthScope.ANY, new UsernamePasswordCredentials(username, password));
                    httpClientBuilder.setDefaultCredentialsProvider(credsProv);
                }
                return httpClientBuilder;
            });

            this.client = new RestHighLevelClient(builder);
            // 初始化健康检测，提前验证连通性
            boolean ping = client.ping(RequestOptions.DEFAULT);
            if (!ping) {
                throw new IOException("OpenSearch ping 探测失败，节点不可达");
            }
            log.info("[OpenSearch] 客户端初始化成功，地址 {}:{}，索引:{}", props.getHost(), props.getPort(), chunkIndex);
        } catch (IOException e) {
            log.warn("[OpenSearch] 初始化IO连接异常，降级空结果:{}", e.getMessage(), e);
        } catch (Exception e) {
            log.warn("[OpenSearch] 初始化未知异常，降级空结果:{}", e.getMessage(), e);
        }
    }

    @PreDestroy
    public void close() {
        if (client != null) {
            try {
                client.close();
                log.info("[OpenSearch] 客户端连接池正常关闭");
            } catch (IOException e) {
                log.warn("[OpenSearch] 关闭客户端IO异常:{}", e.getMessage(), e);
            }
        }
    }

    /**
     * BM25 关键词检索 rag-chunk 索引。
     */
    public List<SearchHitVO> search(SearchRequest request) {
        String query = request.getQuery() == null ? "" : request.getQuery().trim();
        int limit = request.getLimit() != null ? request.getLimit() : props.getDefaultLimit();
        return doSearch(query, request.getKnowledgeBaseIds(), request.getItemIds(), limit);
    }

    /**
     * 使用已改写的查询词进行检索（供检索编排层调用）。
     */
    @Override
    public List<SearchHitVO> searchByQuery(SearchRequest request, String rewriteQuery) {
        int limit = request.getLimit() != null ? request.getLimit() : props.getDefaultLimit();
        String query = rewriteQuery == null ? "" : rewriteQuery.trim();
        return doSearch(query, request.getKnowledgeBaseIds(), request.getItemIds(), limit);
    }

    /**
     * 按原始查询词 + kbIds 检索（供 Java 多路召回内部使用）。
     */
    public List<SearchHitVO> searchByQuery(String query, List<Long> kbIds, int limit) {
        return searchByQuery(query, kbIds, null, limit, null);
    }

    /**
     * 按原始查询词 + 知识库/知识对象范围检索。
     */
    @Override
    public List<SearchHitVO> searchByQuery(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                            Map<String, Object> filters) {
        return doSearch(query != null ? query.trim() : "", kbIds, itemIds, limit, filters);
    }

    /**
     * 按原始查询词 + kbIds 检索（P1 新增：支持额外过滤条件）。
     * @param filters 额外的过滤条件 DSL（已转换为 OpenSearch 格式，可为 null）
     */
    public List<SearchHitVO> searchByQuery(String query, List<Long> kbIds, int limit, Map<String, Object> filters) {
        return searchByQuery(query, kbIds, null, limit, filters);
    }

    private List<SearchHitVO> doSearch(String query, List<Long> kbIds, List<String> itemIds, int limit) {
        return doSearch(query, kbIds, itemIds, limit, null);
    }

    private List<SearchHitVO> doSearch(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                        Map<String, Object> filters) {
        // 快速降级分支
        if (client == null || query.isBlank()) {
            return Collections.emptyList();
        }
        try {
            BoolQueryBuilder bool = QueryBuilders.boolQuery()
                    // 中文 BM25：分词交给 ES 侧 IK analyzer（ik_smart 查）
                    .must(buildKeywordQuery(query, FIELD_CHUNK_TEXT))
                    .should(buildKeywordQuery(query, FIELD_TITLE));
            excludeIneffectiveVersions(bool);

            // kbId Long 类型过滤，不再转字符串，类型匹配索引long字段
            if (kbIds != null && !kbIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_KB_ID, kbIds));
            }
            if (itemIds != null && !itemIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_ITEM_ID, itemIds));
            }

            // P1 新增：合并额外的过滤条件（如果存在）
            if (filters != null && filters.containsKey("bool")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> boolFilters = (Map<String, Object>) filters.get("bool");
                if (boolFilters != null && boolFilters.containsKey("must")) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> mustConditions = (List<Map<String, Object>>) boolFilters.get("must");
                    if (mustConditions != null) {
                        // 简化处理：针对常见的 terms/term 查询
                        for (Map<String, Object> condition : mustConditions) {
                            if (condition.containsKey("terms")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> termsQuery = (Map<String, Object>) condition.get("terms");
                                for (Map.Entry<String, Object> entry : termsQuery.entrySet()) {
                                    bool.filter(QueryBuilders.termsQuery(entry.getKey(), (List<?>) entry.getValue()));
                                }
                            } else if (condition.containsKey("term")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> termQuery = (Map<String, Object>) condition.get("term");
                                for (Map.Entry<String, Object> entry : termQuery.entrySet()) {
                                    @SuppressWarnings("unchecked")
                                    Map<String, Object> fieldValue = (Map<String, Object>) entry.getValue();
                                    if (fieldValue.containsKey("value")) {
                                        bool.filter(QueryBuilders.termQuery(entry.getKey(), fieldValue.get("value")));
                                    }
                                }
                            } else if (condition.containsKey("range")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> rangeQuery = (Map<String, Object>) condition.get("range");
                                for (Map.Entry<String, Object> entry : rangeQuery.entrySet()) {
                                    @SuppressWarnings("unchecked")
                                    Map<String, Object> rangeBounds = (Map<String, Object>) entry.getValue();
                                    org.opensearch.index.query.RangeQueryBuilder rangeBuilder = QueryBuilders.rangeQuery(entry.getKey());
                                    if (rangeBounds.containsKey("gte")) {
                                        rangeBuilder.gte(rangeBounds.get("gte"));
                                    }
                                    if (rangeBounds.containsKey("lte")) {
                                        rangeBuilder.lte(rangeBounds.get("lte"));
                                    }
                                    bool.filter(rangeBuilder);
                                }
                            }
                        }
                    }
                }
            }
            SearchSourceBuilder source = new SearchSourceBuilder()
                    .query(bool)
                    .size(limit)
                    .timeout(new TimeValue(props.getSearchTimeoutSeconds(), TimeUnit.SECONDS));

            org.opensearch.action.search.SearchRequest req = new org.opensearch.action.search.SearchRequest(chunkIndex);
            req.source(source);

            SearchResponse resp = client.search(req, RequestOptions.DEFAULT);
            List<SearchHitVO> hits = new ArrayList<>(limit);
            for (SearchHit hit : resp.getHits().getHits()) {
                Map<String, Object> src = hit.getSourceAsMap();
                String itemId = String.valueOf(src.getOrDefault(FIELD_ITEM_ID, hit.getId()));
                String chunkId = src.get(FIELD_CHUNK_ID) != null
                        ? String.valueOf(src.get(FIELD_CHUNK_ID)) : hit.getId();
                String kbId = String.valueOf(src.getOrDefault(FIELD_KB_ID, ""));
                String title = String.valueOf(src.getOrDefault(FIELD_TITLE, ""));
                String chunkText = String.valueOf(src.getOrDefault(FIELD_CHUNK_TEXT, ""));
                String chunkType = String.valueOf(src.getOrDefault(FIELD_CHUNK_TYPE, ""));
                String sourceType = String.valueOf(src.getOrDefault(FIELD_SOURCE_TYPE, ""));
                String sourceUrl = String.valueOf(src.getOrDefault(FIELD_SOURCE_URL, ""));
                String sourceRef = String.valueOf(src.getOrDefault(FIELD_SOURCE_REF, ""));
                String sectionTitle = String.valueOf(src.getOrDefault("section_title", ""));
                String itemTitle = String.valueOf(src.getOrDefault("item_title", ""));
                String knowledgeType = String.valueOf(src.getOrDefault("knowledge_type", ""));
                Number chunkNoNum = src.get(FIELD_CHUNK_NO) instanceof Number ? (Number) src.get(FIELD_CHUNK_NO) : null;
                float score = hit.getScore();
                double scoreDouble = Float.isNaN(score) ? 0d : (double) score;
                SearchHitVO vo = new SearchHitVO(itemId, title, chunkText, scoreDouble);
                vo.setKbId(kbId);
                vo.setChunkId(chunkId);
                vo.setChunkType(chunkType);
                vo.setSourceType(sourceType);
                vo.setSourceUrl(sourceUrl);
                vo.setSourceRef(sourceRef);
                vo.setSectionTitle(sectionTitle);
                vo.setItemTitle(itemTitle);
                vo.setKnowledgeType(knowledgeType);
                vo.setImageUrl(String.valueOf(src.getOrDefault("image_url", "")));
                String imageObjectKey = src.get("image_object_key") == null ? null : String.valueOf(src.get("image_object_key"));
                if (imageObjectKey != null && !imageObjectKey.isBlank() && !"null".equals(imageObjectKey)) {
                    vo.setImageObjectKey(imageObjectKey);
                }
                Number srcPageNum = src.get("source_page") instanceof Number ? (Number) src.get("source_page") : null;
                if (srcPageNum != null) vo.setSourcePage(srcPageNum.intValue());
                Number totalChunksNum = src.get("total_chunks_in_doc") instanceof Number ? (Number) src.get("total_chunks_in_doc") : null;
                if (totalChunksNum != null) vo.setTotalChunksInDoc(totalChunksNum.intValue());
                Number versionNoNum = src.get(FIELD_VERSION_NO) instanceof Number ? (Number) src.get(FIELD_VERSION_NO) : null;
                if (versionNoNum != null) vo.setVersionNo(versionNoNum.intValue());
                if (chunkNoNum != null) {
                    vo.setChunkNo(chunkNoNum.intValue());
                }
                hits.add(vo);
            }
            return hits;
        } catch (IOException e) {
            log.warn("[OpenSearch] 索引{} 查询IO异常 query:{} kbIds:{} msg:{}",
                    chunkIndex, query, kbIds, e.getMessage(), e);
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("[OpenSearch] 索引{} 查询未知异常 query:{} kbIds:{}",
                    chunkIndex, query, kbIds, e);
            return Collections.emptyList();
        }
    }

    /**
     * 标题加权检索：主要在 title 字段匹配，chunk_text 作为次要匹配。
     * 用于标题/标签召回路。
     */
    public List<SearchHitVO> searchByTitle(String query, List<Long> kbIds, int limit) {
        return searchByTitle(query, kbIds, null, limit, null);
    }

    public List<SearchHitVO> searchByTitle(String query, List<Long> kbIds, int limit,
                                            Map<String, Object> filters) {
        return searchByTitle(query, kbIds, null, limit, filters);
    }

    @Override
    public List<SearchHitVO> searchByTitle(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                            Map<String, Object> filters) {
        if (client == null || query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        try {
            BoolQueryBuilder bool = QueryBuilders.boolQuery()
                    .should(QueryBuilders.matchQuery(FIELD_TITLE, query).boost(3.0f))
                    .should(QueryBuilders.matchQuery(FIELD_CHUNK_TEXT, query).boost(0.5f))
                    .minimumShouldMatch(1);
            excludeIneffectiveVersions(bool);
            if (kbIds != null && !kbIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_KB_ID, kbIds));
            }
            if (itemIds != null && !itemIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_ITEM_ID, itemIds));
            }

            // P1 新增：合并额外的过滤条件（如果存在）
            if (filters != null && filters.containsKey("bool")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> boolFilters = (Map<String, Object>) filters.get("bool");
                if (boolFilters != null && boolFilters.containsKey("must")) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> mustConditions = (List<Map<String, Object>>) boolFilters.get("must");
                    if (mustConditions != null) {
                        for (Map<String, Object> condition : mustConditions) {
                            if (condition.containsKey("terms")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> termsQuery = (Map<String, Object>) condition.get("terms");
                                for (Map.Entry<String, Object> entry : termsQuery.entrySet()) {
                                    bool.filter(QueryBuilders.termsQuery(entry.getKey(), (List<?>) entry.getValue()));
                                }
                            }
                        }
                    }
                }
            }
            SearchSourceBuilder source = new SearchSourceBuilder()
                    .query(bool)
                    .size(limit)
                    .timeout(new TimeValue(props.getSearchTimeoutSeconds(), TimeUnit.SECONDS));

            org.opensearch.action.search.SearchRequest req =
                    new org.opensearch.action.search.SearchRequest(chunkIndex);
            req.source(source);

            SearchResponse resp = client.search(req, RequestOptions.DEFAULT);
            List<SearchHitVO> hits = new ArrayList<>(limit);
            for (SearchHit hit : resp.getHits().getHits()) {
                Map<String, Object> src = hit.getSourceAsMap();
                String itemId = String.valueOf(src.getOrDefault(FIELD_ITEM_ID, hit.getId()));
                String chunkId = src.get(FIELD_CHUNK_ID) != null
                        ? String.valueOf(src.get(FIELD_CHUNK_ID)) : hit.getId();
                String kbId = String.valueOf(src.getOrDefault(FIELD_KB_ID, ""));
                String title = String.valueOf(src.getOrDefault(FIELD_TITLE, ""));
                String chunkText = String.valueOf(src.getOrDefault(FIELD_CHUNK_TEXT, ""));
                String chunkType = String.valueOf(src.getOrDefault(FIELD_CHUNK_TYPE, ""));
                String sourceType = String.valueOf(src.getOrDefault(FIELD_SOURCE_TYPE, ""));
                String sourceUrl = String.valueOf(src.getOrDefault(FIELD_SOURCE_URL, ""));
                String sourceRef = String.valueOf(src.getOrDefault(FIELD_SOURCE_REF, ""));
                String sectionTitle = String.valueOf(src.getOrDefault("section_title", ""));
                String itemTitle = String.valueOf(src.getOrDefault("item_title", ""));
                String knowledgeType = String.valueOf(src.getOrDefault("knowledge_type", ""));
                float score = hit.getScore();
                SearchHitVO vo = new SearchHitVO(itemId, title, chunkText,
                        Float.isNaN(score) ? 0d : (double) score);
                vo.setKbId(kbId);
                vo.setChunkId(chunkId);
                vo.setChunkType(chunkType);
                vo.setSourceType(sourceType);
                vo.setSourceUrl(sourceUrl);
                vo.setSourceRef(sourceRef);
                vo.setSectionTitle(sectionTitle);
                vo.setItemTitle(itemTitle);
                vo.setKnowledgeType(knowledgeType);
                vo.setImageUrl(String.valueOf(src.getOrDefault("image_url", "")));
                String imageObjectKey = src.get("image_object_key") == null ? null : String.valueOf(src.get("image_object_key"));
                if (imageObjectKey != null && !imageObjectKey.isBlank() && !"null".equals(imageObjectKey)) {
                    vo.setImageObjectKey(imageObjectKey);
                }
                Number srcPageNum = src.get("source_page") instanceof Number ? (Number) src.get("source_page") : null;
                if (srcPageNum != null) vo.setSourcePage(srcPageNum.intValue());
                Number totalChunksNum2 = src.get("total_chunks_in_doc") instanceof Number
                        ? (Number) src.get("total_chunks_in_doc") : null;
                if (totalChunksNum2 != null) vo.setTotalChunksInDoc(totalChunksNum2.intValue());
                Number chunkNoNum = src.get(FIELD_CHUNK_NO) instanceof Number
                        ? (Number) src.get(FIELD_CHUNK_NO) : null;
                if (chunkNoNum != null) vo.setChunkNo(chunkNoNum.intValue());
                hits.add(vo);
            }
            return hits;
        } catch (IOException e) {
            log.warn("[OpenSearch] 标题检索IO异常 query:{} msg:{}", query, e.getMessage());
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("[OpenSearch] 标题检索未知异常 query:{}", query, e);
            return Collections.emptyList();
        }
    }

    /**
     * 标签召回检索：在 tags 字段上做 match 查询。
     * 设计依据：{@code RAG平台功能实现状态详细清单.md} §3.9.6
     * 独立标签召回管道作为第5路召回，与标题召回互补。
     */
    public List<SearchHitVO> searchByTags(String query, List<Long> kbIds, int limit) {
        return searchByTags(query, kbIds, null, limit, null);
    }

    public List<SearchHitVO> searchByTags(String query, List<Long> kbIds, int limit,
                                           Map<String, Object> filters) {
        return searchByTags(query, kbIds, null, limit, filters);
    }

    @Override
    public List<SearchHitVO> searchByTags(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                           Map<String, Object> filters) {
        if (client == null || query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        try {
            BoolQueryBuilder bool = QueryBuilders.boolQuery()
                    .should(QueryBuilders.matchQuery(FIELD_TAGS, query).boost(2.0f))
                    .should(QueryBuilders.matchQuery(FIELD_TITLE, query).boost(0.5f))
                    .minimumShouldMatch(1);
            excludeIneffectiveVersions(bool);
            if (kbIds != null && !kbIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_KB_ID, kbIds));
            }
            if (itemIds != null && !itemIds.isEmpty()) {
                bool.filter(QueryBuilders.termsQuery(FIELD_ITEM_ID, itemIds));
            }

            // 合并额外的过滤条件
            if (filters != null && filters.containsKey("bool")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> boolFilters = (Map<String, Object>) filters.get("bool");
                if (boolFilters != null && boolFilters.containsKey("must")) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> mustConditions = (List<Map<String, Object>>) boolFilters.get("must");
                    if (mustConditions != null) {
                        for (Map<String, Object> condition : mustConditions) {
                            if (condition.containsKey("terms")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> termsQuery = (Map<String, Object>) condition.get("terms");
                                for (Map.Entry<String, Object> entry : termsQuery.entrySet()) {
                                    bool.filter(QueryBuilders.termsQuery(entry.getKey(), (List<?>) entry.getValue()));
                                }
                            }
                        }
                    }
                }
            }
            SearchSourceBuilder source = new SearchSourceBuilder()
                    .query(bool)
                    .size(limit)
                    .timeout(new TimeValue(props.getSearchTimeoutSeconds(), TimeUnit.SECONDS));

            org.opensearch.action.search.SearchRequest req =
                    new org.opensearch.action.search.SearchRequest(chunkIndex);
            req.source(source);

            SearchResponse resp = client.search(req, RequestOptions.DEFAULT);
            List<SearchHitVO> hits = new ArrayList<>(limit);
            for (SearchHit hit : resp.getHits().getHits()) {
                Map<String, Object> src = hit.getSourceAsMap();
                String itemId = String.valueOf(src.getOrDefault(FIELD_ITEM_ID, hit.getId()));
                String chunkId = src.get(FIELD_CHUNK_ID) != null
                        ? String.valueOf(src.get(FIELD_CHUNK_ID)) : hit.getId();
                String kbId = String.valueOf(src.getOrDefault(FIELD_KB_ID, ""));
                String title = String.valueOf(src.getOrDefault(FIELD_TITLE, ""));
                String chunkText = String.valueOf(src.getOrDefault(FIELD_CHUNK_TEXT, ""));
                String chunkType = String.valueOf(src.getOrDefault(FIELD_CHUNK_TYPE, ""));
                String sourceType = String.valueOf(src.getOrDefault(FIELD_SOURCE_TYPE, ""));
                String sourceUrl = String.valueOf(src.getOrDefault(FIELD_SOURCE_URL, ""));
                String sourceRef = String.valueOf(src.getOrDefault(FIELD_SOURCE_REF, ""));
                String sectionTitle = String.valueOf(src.getOrDefault("section_title", ""));
                String itemTitle = String.valueOf(src.getOrDefault("item_title", ""));
                String knowledgeType = String.valueOf(src.getOrDefault("knowledge_type", ""));
                float score = hit.getScore();
                SearchHitVO vo = new SearchHitVO(itemId, title, chunkText,
                        Float.isNaN(score) ? 0d : (double) score);
                vo.setKbId(kbId);
                vo.setChunkId(chunkId);
                vo.setChunkType(chunkType);
                vo.setSourceType(sourceType);
                vo.setSourceUrl(sourceUrl);
                vo.setSourceRef(sourceRef);
                vo.setSectionTitle(sectionTitle);
                vo.setItemTitle(itemTitle);
                vo.setKnowledgeType(knowledgeType);
                vo.setImageUrl(String.valueOf(src.getOrDefault("image_url", "")));
                String imageObjectKey = src.get("image_object_key") == null ? null : String.valueOf(src.get("image_object_key"));
                if (imageObjectKey != null && !imageObjectKey.isBlank() && !"null".equals(imageObjectKey)) {
                    vo.setImageObjectKey(imageObjectKey);
                }
                Number srcPageNum = src.get("source_page") instanceof Number ? (Number) src.get("source_page") : null;
                if (srcPageNum != null) vo.setSourcePage(srcPageNum.intValue());
                Number totalChunksNum = src.get("total_chunks_in_doc") instanceof Number
                        ? (Number) src.get("total_chunks_in_doc") : null;
                if (totalChunksNum != null) vo.setTotalChunksInDoc(totalChunksNum.intValue());
                Number versionNoNum = src.get(FIELD_VERSION_NO) instanceof Number ? (Number) src.get(FIELD_VERSION_NO) : null;
                if (versionNoNum != null) vo.setVersionNo(versionNoNum.intValue());
                Number chunkNoNum = src.get(FIELD_CHUNK_NO) instanceof Number
                        ? (Number) src.get(FIELD_CHUNK_NO) : null;
                if (chunkNoNum != null) vo.setChunkNo(chunkNoNum.intValue());
                hits.add(vo);
            }
            return hits;
        } catch (IOException e) {
            log.warn("[OpenSearch] 标签检索IO异常 query:{} msg:{}", query, e.getMessage());
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("[OpenSearch] 标签检索未知异常 query:{}", query, e);
            return Collections.emptyList();
        }
    }
}