package com.airag.infrastructure.gateway;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.item.dto.TaskTriggerResult;
import com.airag.domain.search.dto.ImageInput;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

/**
 * Python 内部服务 HTTP 调用网关。
 *
 * <p>设计依据：{@code RAG内部接口协议（Java↔Python）.md}、{@code RAG双语言部署与交互调用链设计文档.md}</p>
 * <p>封装 rewrite / rerank / multi_recall / task trigger / task recover / task notify 等内部接口调用。</p>
 */
@Component
public class PythonServiceGateway {

    private static final Logger LOGGER = LoggerFactory.getLogger(PythonServiceGateway.class);

    private static final String REWRITE_PATH = "/internal/search/rewrite";
    private static final String OCR_PATH = "/internal/search/ocr";
    private static final String RERANK_PATH = "/internal/search/rerank";
    private static final String ROUTE_PATH = "/internal/search/route";
    private static final String HYDE_PATH = "/internal/search/hyde";
    private static final String MULTIHOP_PATH = "/internal/search/multihop";
    private static final String MULTI_RECALL_PATH = "/internal/search/multi_recall";
    private static final String SIMILARITY_CHECK_PATH = "/internal/search/similarity-check";
    private static final String TASK_TRIGGER_PATH = "/internal/tasks/trigger";
    private static final String TASK_RECOVER_PATH = "/internal/tasks/recover";
    private static final String TASK_NOTIFY_PATH = "/internal/tasks/notify";
    private static final String ASK_PATH = "/internal/search/ask";
    private static final String RECONCILE_SINGLE_PATH = "/internal/reconcile/single";
    private static final String GRAPH_DELETE_BY_ITEM_PATH = "/internal/graph/delete-by-item";
    private static final String GRAPH_DELETE_BY_CHUNK_IDS_PATH = "/internal/graph/delete-by-chunk-ids";
    private static final String GRAPH_ENTITY_SEARCH_PATH = "/internal/search/graph/entity_search";
    private static final String GRAPH_NEIGHBORS_PATH = "/internal/search/graph/neighbors";
    private static final String GRAPH_SUBGRAPH_PATH = "/internal/search/graph/subgraph";
    private static final String RELATIONSHIP_EXPAND_PATH = "/internal/search/graph/relationship-expand";
    private static final String RELATIONSHIP_SOURCE_VALIDATE_PATH = "/internal/relationship-sources/validate";
    private static final String RELATIONSHIP_SOURCE_SYNC_PATH = "/internal/relationship-sources/sync";
    private static final String RELATIONSHIP_SOURCE_REANCHOR_PATH = "/internal/relationship-sources/reanchor";
    private static final String GRAPH_STATS_PATH = "/internal/search/graph/stats";
    private static final String GRAPH_ENTITY_NAMES_PATH = "/internal/search/graph/entity_names";
    private static final String GRAPH_IMPACT_ANALYSIS_PATH = "/internal/search/graph/impact_analysis";
    private static final String GRAPH_FULL_GRAPH_PATH = "/internal/search/graph/full_graph";
    private static final String DECLARED_GRAPH_QUERY_PATH = "/internal/search/graph/declared-query";
    private static final String INFERRED_GRAPH_QUERY_PATH = "/internal/search/graph/inferred-query";
    private static final String EVAL_EXECUTE_PATH = "/internal/eval/execute";
    private static final String TUNING_EXECUTE_PATH = "/internal/tuning/execute";
    private static final String PREVIEW_IMPORT_PATH = "/internal/preview/import";

    /** 调用耗时埋点：经 web 模块 Prometheus registry 暴露 rag_python_call_seconds{path,outcome} */
    private final MeterRegistry meterRegistry;
    /** 慢调用 WARN 日志阈值（毫秒），默认 500，可用 rag.python.slow-call-threshold-ms 覆盖 */
    private static final long DEFAULT_SLOW_CALL_THRESHOLD_MS = 500L;

    @Value("${rag.python.slow-call-threshold-ms:500}")
    private long slowCallThresholdMs = DEFAULT_SLOW_CALL_THRESHOLD_MS;

    private final PythonHttpInvoker pythonHttpInvoker;
    private final PythonServiceProperties properties;

    /**
     * 任务驱动通道：http（默认，原有 HTTP notify）或 rabbitmq。
     * 用 @Value + setter 可选注入，保持现有构造函数签名不变（单测无需 mock MQ）。
     */
    @Value("${rag.task.driver:http}")
    private String taskDriver = "http";

    @Value("${rag.mq.ttl-ms:600000}")
    private String mqTtlMs = "600000";

    private com.airag.infrastructure.gateway.config.RabbitTaskPublisher rabbitTaskPublisher;

    @Autowired(required = false)
    public void setRabbitTaskPublisher(com.airag.infrastructure.gateway.config.RabbitTaskPublisher rabbitTaskPublisher) {
        this.rabbitTaskPublisher = rabbitTaskPublisher;
    }

    /**
     * 仅供单测使用：不接 MeterRegistry，埋点走 no-op，行为与改造前一致。
     */
    public PythonServiceGateway(PythonHttpInvoker pythonHttpInvoker, PythonServiceProperties properties) {
        this(pythonHttpInvoker, properties, null);
    }

    @Autowired
    public PythonServiceGateway(PythonHttpInvoker pythonHttpInvoker, PythonServiceProperties properties,
                                MeterRegistry meterRegistry) {
        this.pythonHttpInvoker = pythonHttpInvoker;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 调用 Python query rewrite 接口。
     *
     * @param query 原始查询词
     * @return 改写结果（含 rewritten_query 和 enhanced_query）
     */
    public RewriteResult rewriteQuery(String query) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        Map<String, Object> response = post(REWRITE_PATH, request);
        Object rewrittenQuery = response.get("rewritten_query");
        if (!(rewrittenQuery instanceof String) || !StringUtils.hasLength((String) rewrittenQuery)) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Python rewrite response invalid");
        }
        Object enhancedQuery = response.get("enhanced_query");
        String enhancedQueryStr = (enhancedQuery instanceof String && StringUtils.hasLength((String) enhancedQuery))
                ? (String) enhancedQuery : null;
        return new RewriteResult((String) rewrittenQuery, enhancedQueryStr);
    }

    /**
     * Query rewrite 返回结果。
     * <p>rewrittenQuery：语义改写后的查询词，用于 BM25 / keyword 检索和 rerank。</p>
     * <p>enhancedQuery：同义词扩展后的查询词，用于向量 embedding，提升召回覆盖面。
     * 当 Python 未返回或为空时，回退使用 rewrittenQuery。</p>
     */
    public static class RewriteResult {
        private final String rewrittenQuery;
        private final String enhancedQuery;

        public RewriteResult(String rewrittenQuery, String enhancedQuery) {
            this.rewrittenQuery = rewrittenQuery;
            this.enhancedQuery = enhancedQuery;
        }

        public String getRewrittenQuery() { return rewrittenQuery; }
        public String getEnhancedQuery() { return enhancedQuery; }

        /** 用于 embedding / 向量检索的最佳查询词，优先返回 enhancedQuery */
        public String getEmbeddingQuery() {
            return enhancedQuery != null ? enhancedQuery : rewrittenQuery;
        }
    }

    /**
     * 查询侧图片 OCR：把 N 张图片的文字抽出来供问答侧并入 query。
     *
     * <p>fail-soft：视觉模型配置缺失、Python 不可用、单图失败等任何异常都降级为空串，
     * 绝不阻断问答主链路（OCR 是增强项，不是必选项）。</p>
     *
     * @param images      待 OCR 图片列表
     * @param modelConfig 视觉模型配置（model/api_url/api_key/timeout），可为 null
     * @return 按图片顺序合并的 OCR 文字；无文字或失败返回空串
     */
    public String ocrImages(List<ImageInput> images, Map<String, Object> modelConfig) {
        if (CollectionUtils.isEmpty(images) || modelConfig == null || modelConfig.isEmpty()) {
            return "";
        }
        try {
            Map<String, Object> request = buildBasePayload();
            List<Map<String, Object>> imagePayload = new ArrayList<>(images.size());
            for (ImageInput image : images) {
                if (image == null || !StringUtils.hasLength(image.getBase64())) {
                    continue;
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("base64", image.getBase64());
                if (image.getMime() != null) {
                    one.put("mime", image.getMime());
                }
                imagePayload.add(one);
            }
            if (imagePayload.isEmpty()) {
                return "";
            }
            request.put("images", imagePayload);
            request.put("model_params", modelConfig);
            Map<String, Object> response = post(OCR_PATH, request);
            Object merged = response.get("merged_text");
            return merged instanceof String ? (String) merged : "";
        } catch (RuntimeException e) {
            LOGGER.warn("【查询侧OCR】降级为空串 | reason={}", e.getMessage());
            return "";
        }
    }

    /**
     * 调用 Python 查询路由接口，分类 query 是否需要检索。
     *
     * @param query 用户原始查询
     * @return 路由结果（direct=无需检索；rag=走知识库检索）
     */
    public RouteResult routeQuery(String query) {
        return routeQuery(query, null);
    }

    /**
     * 调用 Python 查询路由接口，下发 kb_model 解析出的 LLM 配置。
     *
     * @param query       用户原始查询
     * @param modelConfig LLM 配置（model_name/api_url/api_key/max_tokens），可为 null
     * @return 路由结果（direct=无需检索；rag=走知识库检索）
     */
    public RouteResult routeQuery(String query, Map<String, Object> modelConfig) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        if (modelConfig != null && !modelConfig.isEmpty()) {
            request.put("model_params", modelConfig);
        }
        Map<String, Object> response = post(ROUTE_PATH, request);
        Object route = response.get("route");
        boolean direct = "direct".equals(route);
        Object reason = response.get("reason");
        return new RouteResult(direct, reason == null ? "" : String.valueOf(reason));
    }

    /**
     * 查询路由返回结果。
     * <p>direct=true 表示闲聊/常识问题，无需检索；direct=false 走知识库检索。</p>
     */
    public static class RouteResult {
        private final boolean direct;
        private final String reason;

        public RouteResult(boolean direct, String reason) {
            this.direct = direct;
            this.reason = reason;
        }

        public boolean isDirect() { return direct; }
        public String getReason() { return reason; }
    }

    /**
     * 统一意图路由（§12）：调用 Python 三分类接口 chat/kb/web。
     *
     * <p>沿用同一个 {@code /internal/search/route} 网关接口，只传 {@code mode=intent}；
     * 不新建第二套网关。显式档位（调用方已指定）时原样回显并跳过 LLM 判定。</p>
     *
     * @param query            用户原始查询
     * @param explicitIntent   调用方显式指定的档位（chat/kb/web），可为 null
     * @return 意图结果；Python 未返回合法档位时保守回 kb（走原有知识库链路）
     */
    public IntentRouteResult routeIntent(String query, String explicitIntent) {
        return routeIntent(query, explicitIntent, null);
    }

    /**
     * 统一意图路由，下发 kb_model 解析出的 LLM 配置。
     *
     * @param query            用户原始查询
     * @param explicitIntent   调用方显式指定的档位（chat/kb/web），可为 null
     * @param modelConfig      LLM 配置（model_name/api_url/api_key/max_tokens），可为 null
     * @return 意图结果；Python 未返回合法档位时保守回 kb（走原有知识库链路）
     */
    public IntentRouteResult routeIntent(String query, String explicitIntent,
                                         Map<String, Object> modelConfig) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        request.put("mode", "intent");
        if (explicitIntent != null && !explicitIntent.isBlank()) {
            request.put("intent", explicitIntent);
        }
        if (modelConfig != null && !modelConfig.isEmpty()) {
            request.put("model_params", modelConfig);
        }
        Map<String, Object> response = post(ROUTE_PATH, request);
        Object intent = response == null ? null : response.get("intent");
        Object reason = response == null ? null : response.get("reason");
        com.airag.domain.search.vo.SearchIntent parsed =
            com.airag.domain.search.vo.SearchIntent.parse(intent == null ? null : intent.toString());
        // 保守回退：非法值/缺字段一律回 kb，绝不让判定失败变成空结果或误入联网档
        com.airag.domain.search.vo.SearchIntent safe = parsed == null
            ? com.airag.domain.search.vo.SearchIntent.KB : parsed;
        return new IntentRouteResult(safe, reason == null ? "" : String.valueOf(reason), parsed != null);
    }

    /** 统一意图路由结果。 */
    public static class IntentRouteResult {
        private final com.airag.domain.search.vo.SearchIntent intent;
        private final String reason;
        private final boolean classified;

        public IntentRouteResult(com.airag.domain.search.vo.SearchIntent intent,
                                 String reason, boolean classified) {
            this.intent = intent;
            this.reason = reason;
            this.classified = classified;
        }

        public com.airag.domain.search.vo.SearchIntent getIntent() { return intent; }
        public String getReason() { return reason; }
        /** true=Python 给出了合法档位；false=保守回退 kb。 */
        public boolean isClassified() { return classified; }
    }

    /**
     * 调用 Python HyDE 接口：LLM 生成假设答案文档，用于替代 query 做向量检索。
     *
     * @param query 用户原始查询
     * @return 假设文档；失败或未配置时返回空字符串（调用方回退原始 query）
     */
    public String hyde(String query) {
        return hyde(query, null);
    }

    /**
     * 调用 Python HyDE 接口，下发 kb_model 解析出的 LLM 配置。
     *
     * <p>Python 端只认 {@code model_params}；未传时直接返回空假设文档，调用方回退原 query。</p>
     *
     * @param query       用户原始查询
     * @param modelConfig LLM 配置（model_name/api_url/api_key/max_tokens），可为 null
     * @return 假设文档；失败或未配置时返回空字符串（调用方回退原始 query）
     */
    public String hyde(String query, Map<String, Object> modelConfig) {
        if (modelConfig == null || modelConfig.isEmpty()) {
            return "";
        }
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        request.put("model_params", modelConfig);
        try {
            Map<String, Object> response = post(HYDE_PATH, request);
            Object doc = response.get("hypothetical_doc");
            return doc == null ? "" : String.valueOf(doc);
        } catch (RuntimeException e) {
            LOGGER.warn("Python hyde call failed, fallback to raw query | query={}", query, e);
            return "";
        }
    }

    /**
     * 调用 Python 多跳识别接口：判断 query 是否需要综合多篇文档/实体关系。
     *
     * @param query 用户原始查询
     * @return true=多跳问题；失败或未配置时保守返回 false
     */
    public boolean isMultiHop(String query) {
        return isMultiHop(query, null);
    }

    /**
     * 调用 Python 多跳识别接口，下发 kb_model 解析出的 LLM 配置。
     *
     * @param query       用户原始查询
     * @param modelConfig LLM 配置（model_name/api_url/api_key/max_tokens），可为 null
     * @return true=多跳问题；失败或未配置时保守返回 false
     */
    public boolean isMultiHop(String query, Map<String, Object> modelConfig) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        if (modelConfig != null && !modelConfig.isEmpty()) {
            request.put("model_params", modelConfig);
        }
        try {
            Map<String, Object> response = post(MULTIHOP_PATH, request);
            return Boolean.TRUE.equals(response.get("is_multihop"));
        } catch (RuntimeException e) {
            LOGGER.warn("Python multihop call failed, treat as non-multihop | query={}", query, e);
            return false;
        }
    }

    /**
     * 调用 Python rerank 接口。
     *
     * @param query       搜索查询词
     * @param candidates  待重排候选结果
     * @param modelConfig Reranker 模型配置（modelCode, apiUrl 等，可为 null）
     * @return 重排后的候选结果
     */
    public List<SearchHitVO> rerank(String query, List<SearchHitVO> candidates,
                                    Map<String, Object> modelConfig) {
        if (CollectionUtils.isEmpty(candidates)) {
            return Collections.emptyList();
        }
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        request.put("candidates", buildCandidatePayload(candidates));
        if (modelConfig != null && !modelConfig.isEmpty()) {
            request.put("model_params", modelConfig);
        }
        Map<String, Object> response = post(RERANK_PATH, request);
        Object rerankCandidates = response.get("candidates");
        if (!(rerankCandidates instanceof List)) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Python rerank response invalid");
        }
        return mapCandidates((List<?>) rerankCandidates);
    }

    /**
     * L3 影子模式：文档相似度预检（只报告不拦截）。
     *
     * <p>任何异常都降级为空结果：影子模式绝不能因为 Python 不可用而阻断上传主流程。
     * 返回 map{matches:[{itemId,title,chunkId,score}], degraded:bool}。</p>
     */
    public Map<String, Object> similarityCheck(String text, String kbId, String excludeItemId,
                                               double threshold, int topK,
                                               Map<String, Object> embeddingConfig) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("matches", Collections.emptyList());
        result.put("degraded", Boolean.TRUE);
        try {
            Map<String, Object> request = buildBasePayload();
            request.put("text", text == null ? "" : text);
            request.put("kb_id", kbId);
            if (excludeItemId != null) request.put("exclude_item_id", excludeItemId);
            request.put("threshold", threshold);
            request.put("top_k", topK);
            if (embeddingConfig != null && !embeddingConfig.isEmpty()) {
                request.put("embedding_config", embeddingConfig);
            }
            Map<String, Object> response = post(SIMILARITY_CHECK_PATH, request);
            Object matches = response.get("matches");
            result.put("matches", matches instanceof List ? new ArrayList<Map<String, Object>>((List<Map<String, Object>>) matches) : Collections.emptyList());
            result.put("degraded", Boolean.TRUE.equals(response.get("degraded")));
        } catch (RuntimeException e) {
            LOGGER.warn("【L3影子比对】调用降级，不影响上传 | kbId={} | reason={}", kbId, e.getMessage());
        }
        return result;
    }

    public TaskTriggerResult triggerTask(Map<String, Object> directTaskPayload) {
        Map<String, Object> request = buildBasePayload();
        request.put("direct_task", directTaskPayload);
        Map<String, Object> response = post(TASK_TRIGGER_PATH, request);
        TaskTriggerResult result = new TaskTriggerResult();
        result.setMode(asString(response.get("mode")));
        Object triggeredCount = response.get("triggered_count");
        if (triggeredCount instanceof Number) {
            result.setTriggeredCount(Integer.valueOf(((Number) triggeredCount).intValue()));
        }
        Object results = response.get("results");
        if (results instanceof List) {
            List<Map<String, Object>> mapped = new ArrayList<Map<String, Object>>();
            for (Object item : (List<?>) results) {
                if (item instanceof Map) {
                    mapped.add(new LinkedHashMap<String, Object>((Map<String, Object>) item));
                }
            }
            result.setResults(mapped);
        }
        return result;
    }

    /**
     * 发送同步 POST 请求到 Python 服务。
     *
     * @param path    Python 服务路径
     * @param payload 请求体
     * @return 返回体映射
     */
    private Map<String, Object> post(String path, Map<String, Object> payload) {
        long startNanos = System.nanoTime();
        String outcome = "success";
        try {
            Map<String, Object> body = pythonHttpInvoker.postJson(
                buildUrl(path),
                payload,
                Math.max(properties.getConnectTimeoutMs(), properties.getReadTimeoutMs())
            );
            if (body == null) {
                throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Python response body is empty");
            }
            return body;
        } catch (BizException exception) {
            outcome = "error";
            LOGGER.error("Python service call failed, path={}", path, exception);
            throw exception;
        } catch (RuntimeException exception) {
            outcome = "error";
            LOGGER.error("Python service call failed, path={}", path, exception);
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Python service call failed");
        } finally {
            recordCallMetric(path, outcome, startNanos);
        }
    }

    /**
     * 记录单次 Python 调用耗时：Timer 指标（按 path/outcome 维度）+ 慢调用 WARN 日志。
     *
     * <p>用实测数据替代散落在 SearchDomainService 的 currentTimeMillis() 估算：
     * Prometheus 可查 rag_python_call_seconds_count/sum/max{path="/internal/search/rerank"}，
     * 直接回答「rerank 到底慢不慢、慢在哪个接口」。MeterRegistry 为 null（单测）时仅保留慢日志。</p>
     */
    private void recordCallMetric(String path, String outcome, long startNanos) {
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        if (meterRegistry != null) {
            Timer.builder("rag.python.call")
                    .description("Java to Python internal call latency")
                    .tag("path", path)
                    .tag("outcome", outcome)
                    .register(meterRegistry)
                    .record(elapsedMs, TimeUnit.MILLISECONDS);
        }
        if (elapsedMs >= slowCallThresholdMs) {
            LOGGER.warn("【Python调用耗时】慢调用 path={} cost={}ms outcome={} traceId={}",
                    path, elapsedMs, outcome, TraceIdHolder.getOrCreate());
        }
    }

    /**
     * 构建基础调用参数。
     *
     * @return 基础调用参数
     */
    private Map<String, Object> buildBasePayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("trace_id", TraceIdHolder.getOrCreate());
        payload.put("caller", properties.getCaller());
        return payload;
    }

    /**
     * 构建 Python 候选列表请求体。
     *
     * @param candidates 候选结果
     * @return 候选列表请求体
     */
    private List<Map<String, Object>> buildCandidatePayload(List<SearchHitVO> candidates) {
        List<Map<String, Object>> payload = new ArrayList<Map<String, Object>>(candidates.size());
        for (SearchHitVO candidate : candidates) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("chunk_id", candidate.getChunkId());
            item.put("item_id", candidate.getItemId());
            item.put("title", candidate.getTitle());
            item.put("snippet", candidate.getSnippet());
            item.put("score", candidate.getScore());
            payload.add(item);
        }
        return payload;
    }

    /**
     * 将 Python 候选结果转换为 Java 搜索结果对象。
     *
     * @param candidates Python 返回候选列表
     * @return Java 搜索结果列表
     */
    private List<SearchHitVO> mapCandidates(List<?> candidates) {
        List<SearchHitVO> hits = new ArrayList<SearchHitVO>(candidates.size());
        for (Object candidate : candidates) {
            if (!(candidate instanceof Map)) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) candidate;
            SearchHitVO hit = new SearchHitVO();
            hit.setChunkId(asString(item.get("chunk_id")));
            hit.setItemId(asString(item.get("item_id")));
            hit.setTitle(asString(item.get("title")));
            hit.setSnippet(asString(item.get("snippet")));
            hit.setSnippetLength(hit.getSnippet() != null ? hit.getSnippet().length() : 0);
            hit.setScore(asDouble(item.get("score")));
            hits.add(hit);
        }
        return hits;
    }

    /**
     * 拼接 Python 服务完整 URL。
     *
     * @param path 接口路径
     * @return 完整 URL
     */
    private String buildUrl(String path) {
        return StringUtils.trimTrailingCharacter(properties.getBaseUrl(), '/') + path;
    }

    /**
     * 安全转换对象为字符串。
     *
     * @param value 输入值
     * @return 字符串结果
     */
    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 安全转换对象为双精度分值。
     *
     * @param value 输入值
     * @return 分值结果
     */
    private Double asDouble(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof String && StringUtils.hasLength((String) value)) {
            return Double.valueOf((String) value);
        }
        return null;
    }

    /**
     * 调用 Python 多路召回接口。
     * 支持 vector / keyword / title_tag / hybrid 四种 searchMode。
     * 失败时返回空列表，不抛出异常（由调用方决定是否降级到本地 OpenSearch）。
     *
     * @param query      查询词（已经过 rewrite）
     * @param kbIds      限定知识库 ID 列表（可为 null）
     * @param searchMode 召回模式
     * @param topK       最大返回数
     * @return 多路召回候选结果
     */
    public List<SearchHitVO> multiRecall(String query, List<Long> kbIds, String searchMode, int topK) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        if (kbIds != null && !kbIds.isEmpty()) {
            List<String> kbStrIds = new ArrayList<String>(kbIds.size());
            for (Long id : kbIds) {
                kbStrIds.add(String.valueOf(id));
            }
            request.put("kb_ids", kbStrIds);
        }
        request.put("search_mode", searchMode == null ? "hybrid" : searchMode);
        request.put("top_k", topK);
        try {
            Map<String, Object> response = post(MULTI_RECALL_PATH, request);
            Object results = response.get("results");
            if (!(results instanceof List)) {
                return Collections.emptyList();
            }
            return mapMultiRecallResults((List<?>) results);
        } catch (RuntimeException e) {
            LOGGER.warn("Python multi_recall call failed, falling back to empty list", e);
            return Collections.emptyList();
        }
    }

    private List<SearchHitVO> mapMultiRecallResults(List<?> results) {
        List<SearchHitVO> hits = new ArrayList<SearchHitVO>(results.size());
        for (Object r : results) {
            if (!(r instanceof Map)) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) r;
            SearchHitVO hit = new SearchHitVO();
            hit.setItemId(asString(item.get("item_id")));
            hit.setKbId(asString(item.get("kb_id")));
            hit.setChunkId(asString(item.get("chunk_id")));
            hit.setTitle(asString(item.get("title")));
            hit.setSnippet(asString(item.get("chunk_text")));
            hit.setSnippetLength(hit.getSnippet() != null ? hit.getSnippet().length() : 0);
            // 分数兼容：multi-recall 用 fused_score，GraphRAG 实体/子图检索用 match_score
            Double score = asDouble(item.get("fused_score"));
            if (score == null) {
                score = asDouble(item.get("match_score"));
            }
            if (score == null) {
                score = asDouble(item.get("score"));
            }
            hit.setScore(score);
            hit.setChunkType(asString(item.get("chunk_type")));
            hit.setSectionTitle(asString(item.get("section_title")));
            hit.setSourceType(asString(item.get("source_type")));
            hit.setSourceUrl(asString(item.get("source_url")));
            hit.setSourceRef(asString(item.get("source_ref")));
            hit.setKnowledgeType(asString(item.get("knowledge_type")));
            Object chunkNoObj = item.get("chunk_no");
            if (chunkNoObj instanceof Number) {
                hit.setChunkNo(((Number) chunkNoObj).intValue());
            }
            hit.setImageUrl(asString(item.get("image_url")));
            hit.setImageObjectKey(asString(item.get("image_object_key")));
            Object pyPage = item.get("source_page");
            if (pyPage instanceof Number) {
                hit.setSourcePage(((Number) pyPage).intValue());
            }
            hits.add(hit);
        }
        return hits;
    }

    /**
     * 调用 Python recover 接口回收长时间无心跳的 processing 任务。
     *
     * @param staleTimeoutSeconds 超时阈值（秒）
     * @return 被回收的任务列表
     */
    public List<Map<String, Object>> recoverStaleTasks(int staleTimeoutSeconds) {
        Map<String, Object> request = buildBasePayload();
        request.put("stale_timeout_seconds", staleTimeoutSeconds);
        try {
            Map<String, Object> response = post(TASK_RECOVER_PATH, request);
            Object recovered = response.get("recovered");
            if (recovered instanceof List) {
                List<Map<String, Object>> result = new ArrayList<>();
                for (Object item : (List<?>) recovered) {
                    if (item instanceof Map) {
                        result.add(new LinkedHashMap<>((Map<String, Object>) item));
                    }
                }
                return result;
            }
            return Collections.emptyList();
        } catch (RuntimeException e) {
            LOGGER.warn("Python recover call failed, returning empty list", e);
            return Collections.emptyList();
        }
    }

    /**
     * fire-and-forget 通知 Python 执行指定任务。只传 task_code，不等待执行结果，
     * Python 后台异步执行完成后通过 callback URL 回调 Java 更新状态。
     *
     * @param taskCode 任务编码
     */
    public void notifyTask(String taskCode) {
        // 通道分流：driver=rabbitmq 且模板就绪时走 MQ（只投递 task_code，Python consumer 自行查 kb_task 消费）；
        // 任何异常都降级到原 HTTP 路径，HTTP 再失败则由 TaskCompensationScheduler 兜底——双保险。
        if ("rabbitmq".equalsIgnoreCase(taskDriver) && rabbitTaskPublisher != null) {
            try {
                rabbitTaskPublisher.publish(taskCode, mqTtlMs);
                LOGGER.info("Task notify via MQ | taskCode={}", taskCode);
                return;
            } catch (Exception e) {
                LOGGER.warn("MQ notify failed, fallback to HTTP. taskCode={}", taskCode, e);
            }
        }
        Map<String, Object> request = buildBasePayload();
        request.put("task_code", taskCode);
        try {
            post(TASK_NOTIFY_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python notify call failed, task will be retried by scheduler. taskCode={}", taskCode, e);
        }
    }

    /**
     * 调用 Python ask (LLM 问答) 接口。
     *
     * @param query       用户问题
     * @param context     检索到的上下文片段
     * @param modelConfig LLM 模型配置（modelCode, apiUrl 等，可为 null）
     * @return 问答结果 map，包含 answer 字段
     * @deprecated v2.0：LLM 调用已迁移到 Java 侧 {@link com.airag.application.search.AskUseCase}，
     *             不再经过 Python 中转。保留此方法仅用于回退场景。
     */
    @Deprecated
    public Map<String, Object> ask(String query, List<Map<String, Object>> context,
                                   Map<String, Object> modelConfig) {
        Map<String, Object> request = buildBasePayload();
        request.put("query", query);
        request.put("context", context);
        if (modelConfig != null && !modelConfig.isEmpty()) {
            request.put("model_params", modelConfig);
        }
        try {
            return post(ASK_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python ask call failed, returning placeholder answer", e);
            Map<String, Object> fallback = new LinkedHashMap<String, Object>();
            fallback.put("answer", "");
            return fallback;
        }
    }

    /**
     * 实体锚定检索：按实体名查找 Neo4j 中关联的分块。
     * 用于第四路 GraphRAG 召回。
     *
     * @param kbIds        知识库 ID 列表
     * @param entityNames  从 query 中提取的实体名称列表
     * @param topK         最大返回数
     * @return 实体关联分块的搜索结果
     */
    public List<SearchHitVO> graphEntitySearch(List<String> kbIds, List<String> entityNames, int topK) {
        if (CollectionUtils.isEmpty(entityNames) || CollectionUtils.isEmpty(kbIds)) {
            return Collections.emptyList();
        }
        Map<String, Object> request = buildBasePayload();
        request.put("kb_ids", kbIds);
        request.put("entity_names", entityNames);
        request.put("top_k", topK);
        try {
            Map<String, Object> response = post(GRAPH_ENTITY_SEARCH_PATH, request);
            Object results = response.get("results");
            if (!(results instanceof List)) {
                return Collections.emptyList();
            }
            return mapMultiRecallResults((List<?>) results);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph entity_search call failed, returning empty list", e);
            return Collections.emptyList();
        }
    }

    /**
     * 关系增强检索：只接受已完成知识库解析和权限过滤后的 KB ID；任何图故障均返回空候选。
     */
    public List<SearchHitVO> relationshipExpand(List<String> kbIds,
                                                 String sourceNamespace,
                                                 List<String> anchorEntityIds,
                                                 int maxHops,
                                                 int neighborLimit,
                                                 int chunkLimit,
                                                 List<String> allowedRelations) {
        if (CollectionUtils.isEmpty(kbIds)
                || CollectionUtils.isEmpty(anchorEntityIds)
                || !StringUtils.hasText(sourceNamespace)) {
            return Collections.emptyList();
        }
        Map<String, Object> request = buildBasePayload();
        request.put("kb_ids", kbIds);
        request.put("source_namespace", sourceNamespace);
        request.put("anchor_entity_ids", anchorEntityIds);
        request.put("max_hops", maxHops);
        request.put("neighbor_limit", neighborLimit);
        request.put("chunk_limit", chunkLimit);
        request.put("allowed_relations", allowedRelations == null ? Collections.emptyList() : allowedRelations);
        try {
            Map<String, Object> response = post(RELATIONSHIP_EXPAND_PATH, request);
            Object candidates = response.get("candidates");
            if (!(candidates instanceof List)) {
                return Collections.emptyList();
            }
            return mapRelationshipCandidates((List<?>) candidates);
        } catch (RuntimeException e) {
            LOGGER.warn("Python relationship-expand call failed, returning baseline-only results", e);
            return Collections.emptyList();
        }
    }

    private List<SearchHitVO> mapRelationshipCandidates(List<?> candidates) {
        List<SearchHitVO> hits = new ArrayList<SearchHitVO>(candidates.size());
        for (Object candidate : candidates) {
            if (!(candidate instanceof Map)) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) candidate;
            String itemId = asString(item.get("item_id"));
            String chunkText = asString(item.get("chunk_text"));
            if (!StringUtils.hasText(itemId) || !StringUtils.hasText(chunkText)) {
                continue;
            }
            SearchHitVO hit = new SearchHitVO();
            hit.setItemId(itemId);
            hit.setKbId(asString(item.get("kb_id")));
            hit.setTitle(asString(item.get("title")));
            hit.setSnippet(chunkText);
            hit.setSnippetLength(chunkText.length());
            hit.setScore(1.0d);
            Map<String, Object> metadata = new LinkedHashMap<String, Object>();
            metadata.put("source", "relationship");
            metadata.put("anchor", asString(item.get("anchor")));
            metadata.put("relation", item.get("relation"));
            metadata.put("hop", item.get("hop"));
            metadata.put("path", item.get("path"));
            hit.setMetadata(metadata);
            hits.add(hit);
        }
        return hits;
    }

    /**
     * 校验声明式关系 manifest；该操作不写入 Neo4j，仅返回受限统计与错误列表。
     */
    public Map<String, Object> validateRelationshipSource(Map<String, Object> manifest) {
        return relationshipSourceRequest(RELATIONSHIP_SOURCE_VALIDATE_PATH, manifest, true, null);
    }

    /**
     * 同步声明式关系 manifest。Java 控制面已完成知识库权限校验；Python 继续执行开关、schema
     * 和来源范围校验。失败返回受控报告，绝不影响正文和既有推断图。
     */
    public Map<String, Object> syncRelationshipSource(Map<String, Object> manifest, boolean dryRun) {
        return relationshipSourceRequest(RELATIONSHIP_SOURCE_SYNC_PATH, manifest, dryRun, null);
    }

    /**
     * 同步声明式关系 manifest，并将 Java 控制面创建的同步关联信息传递给 Python。
     *
     * <p>仅真实同步传入该上下文；它不创建异步任务、队列消息或回调。</p>
     */
    public Map<String, Object> syncRelationshipSource(
            Map<String, Object> manifest, boolean dryRun, RelationshipSyncRunContext runContext) {
        return relationshipSourceRequest(RELATIONSHIP_SOURCE_SYNC_PATH, manifest, dryRun, runContext);
    }

    /**
     * 仅使用服务端保存的 manifest 范围补建 declared 实体到既有正文 Chunk 的锚点。
     *
     * <p>该内部调用不替换声明实体或 {@code RELATES_TO} 关系，不影响 inferred 图、其他来源、
     * Chunk、Document、Qdrant 或 OpenSearch；远程异常转换为受控失败报告，供调度器退避恢复。</p>
     *
     * @param manifest Java 控制面生成并持久化的受控 manifest
     * @return Python 内部服务的补锚报告
     */
    public Map<String, Object> reanchorRelationshipSource(Map<String, Object> manifest) {
        return relationshipSourceRequest(RELATIONSHIP_SOURCE_REANCHOR_PATH, manifest, false, null);
    }

    private Map<String, Object> relationshipSourceRequest(
            String path, Map<String, Object> manifest, boolean dryRun, RelationshipSyncRunContext runContext) {
        if (manifest == null || manifest.isEmpty()) {
            return relationshipSourceFailure("manifest is required");
        }
        Map<String, Object> request = buildBasePayload();
        if (runContext != null) {
            request.put("trace_id", runContext.getTraceId());
            request.put("run_id", runContext.getRunId());
        }
        request.put("manifest", manifest);
        if (RELATIONSHIP_SOURCE_SYNC_PATH.equals(path)) {
            request.put("dryRun", dryRun);
        }
        try {
            return post(path, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python relationship source call failed, path={}", path, e);
            return relationshipSourceFailure("relationship source service unavailable");
        }
    }

    private Map<String, Object> relationshipSourceFailure(String error) {
        Map<String, Object> fallback = new LinkedHashMap<String, Object>();
        fallback.put("accepted", false);
        fallback.put("errors", Collections.singletonList(error));
        return fallback;
    }

    /**
     * 图邻居扩展：从给定实体出发做 N-hop 扩展，返回邻居和关联分块。
     *
     * @param entityName 起始实体名称
     * @param kbId       知识库 ID
     * @param hops       跳数（1-3）
     * @param topK       最大返回分块数
     * @return 邻居扩展结果 map，包含 neighbors 和 chunks
     */
    public Map<String, Object> graphNeighbors(String entityName, String kbId, int hops, int topK) {
        Map<String, Object> request = buildBasePayload();
        request.put("entity_name", entityName);
        request.put("kb_id", kbId);
        request.put("hops", hops);
        request.put("top_k", topK);
        try {
            return post(GRAPH_NEIGHBORS_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph neighbors call failed for entity={}", entityName, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("neighbors", Collections.emptyList());
            fallback.put("chunks", Collections.emptyList());
            return fallback;
        }
    }

    /**
     * 图谱统计：查询指定知识库的知识图谱统计信息。
     *
     * @param kbId 知识库 ID
     * @return 图谱统计 map，包含 entity_count, relation_count, relation_type_count
     */
    public Map<String, Object> graphStats(String kbId) {
        Map<String, Object> request = buildBasePayload();
        request.put("kb_id", kbId);
        try {
            return post(GRAPH_STATS_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph stats call failed for kbId={}", kbId, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("kb_id", kbId);
            fallback.put("entity_count", 0);
            fallback.put("relation_count", 0);
            fallback.put("relation_type_count", 0);
            return fallback;
        }
    }

    /**
     * 实体名补全：供前端图谱预设问法选择实体，失败降级为空列表。
     */
    public List<Map<String, Object>> graphEntityNames(String kbId, String keyword) {
        Map<String, Object> request = buildBasePayload();
        request.put("kb_id", kbId);
        request.put("keyword", keyword == null ? "" : keyword);
        request.put("limit", 50);
        try {
            Map<String, Object> response = post(GRAPH_ENTITY_NAMES_PATH, request);
            Object entities = response.get("entities");
            if (entities instanceof List<?> list) {
                List<Map<String, Object>> result = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        result.add(new LinkedHashMap<>((Map<String, Object>) map));
                    }
                }
                return result;
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph entity names call failed for kbId={}", kbId, e);
        }
        return Collections.emptyList();
    }

    /**
     * 局部子图检索：从多个实体出发做 N-hop 扩展，返回结构化子图。
     *
     * @param kbId        知识库 ID
     * @param entityNames 起始实体名称列表
     * @param hops        跳数（1-3）
     * @param topK        最大返回分块数
     * @return 子图 map，包含 nodes、edges、chunks
     */
    public Map<String, Object> graphSubgraph(String kbId, List<String> entityNames, int hops, int topK) {
        Map<String, Object> request = buildBasePayload();
        request.put("kb_id", kbId);
        request.put("entity_names", entityNames);
        request.put("hops", hops);
        request.put("top_k", topK);
        try {
            return post(GRAPH_SUBGRAPH_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph subgraph call failed for kbId={}, entities={}", kbId, entityNames, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("nodes", Collections.emptyList());
            fallback.put("edges", Collections.emptyList());
            fallback.put("chunks", Collections.emptyList());
            fallback.put("graph_text", "");
            return fallback;
        }
    }

    /**
     * 子图检索并返回关联分块（多跳问题补充召回用）。
     *
     * <p>复用 {@link #graphSubgraph}，仅解析其 chunks 字段为 {@link SearchHitVO}。
     * 分块 score 取自 match_score，与实体锚定召回同源。</p>
     */
    public List<SearchHitVO> graphSubgraphChunks(String kbId, List<String> entityNames, int hops, int topK) {
        Map<String, Object> response = graphSubgraph(kbId, entityNames, hops, topK);
        Object chunks = response.get("chunks");
        if (!(chunks instanceof List)) {
            return Collections.emptyList();
        }
        List<SearchHitVO> hits = new ArrayList<>();
        for (Object c : (List<?>) chunks) {
            if (!(c instanceof Map)) {
                continue;
            }
            Map<?, ?> item = (Map<?, ?>) c;
            SearchHitVO hit = new SearchHitVO();
            hit.setItemId(asString(item.get("item_id")));
            hit.setKbId(asString(item.get("kb_id")));
            hit.setChunkId(asString(item.get("chunk_id")));
            hit.setSnippet(asString(item.get("chunk_text")));
            hit.setSnippetLength(hit.getSnippet() != null ? hit.getSnippet().length() : 0);
            hit.setScore(asDouble(item.get("match_score")));
            hits.add(hit);
        }
        return hits;
    }

    /**
     * 影响分析：从指定实体出发做 BFS 图遍历，分析变更影响范围。
     * 影响等级由 impact_rules 规则匹配决定，深度衰减：HIGH→MEDIUM→LOW。
     *
     * @param kbId        知识库 ID
     * @param entityName  变更的实体名称
     * @param maxDepth    BFS 扩展深度（1-3）
     * @param impactRules 关系→影响等级映射列表
     * @return 影响分析结果 map，包含 direct/high/medium/low 四个列表
     */
    public Map<String, Object> graphImpactAnalysis(String kbId, String entityName,
                                                    int maxDepth, List<Map<String, Object>> impactRules) {
        Map<String, Object> request = buildBasePayload();
        request.put("kb_id", kbId);
        request.put("entity_name", entityName);
        request.put("max_depth", maxDepth);
        request.put("impact_rules", impactRules != null ? impactRules : Collections.emptyList());
        try {
            return post(GRAPH_IMPACT_ANALYSIS_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph impact_analysis call failed for kbId={} entity={}", kbId, entityName, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("direct", Collections.emptyList());
            fallback.put("high", Collections.emptyList());
            fallback.put("medium", Collections.emptyList());
            fallback.put("low", Collections.emptyList());
            return fallback;
        }
    }

    /**
     * 获取知识库全量图谱数据（所有节点+边），供前端 vis-network 可视化。
     *
     * @param kbId 知识库 ID
     * @return 全图数据 map，包含 nodes 和 edges 两个列表
     */
    public Map<String, Object> graphFullGraph(String kbId) {
        return graphFullGraph(kbId, "inferred", null);
    }

    /**
     * 获取受来源筛选的图谱数据。默认调用方仍使用 inferred，只有显式选择才读取声明式关系。
     *
     * @param kbId 知识库 ID
     * @param sourceKind inferred、declared 或 all
     * @param sourceNamespace 可选声明式来源命名空间
     * @return 全图数据 map，包含 nodes 和 edges 两个列表
     */
    public Map<String, Object> graphFullGraph(String kbId, String sourceKind, String sourceNamespace) {
        Map<String, Object> request = buildBasePayload();
        request.put("kb_id", kbId);
        request.put("source_kind", sourceKind == null ? "inferred" : sourceKind);
        if (StringUtils.hasText(sourceNamespace)) {
            request.put("source_namespace", sourceNamespace);
        }
        try {
            return post(GRAPH_FULL_GRAPH_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python graph full_graph call failed for kbId={} sourceKind={}", kbId, sourceKind, e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("nodes", Collections.emptyList());
            fallback.put("edges", Collections.emptyList());
            return fallback;
        }
    }

    /**
     * 声明式关系图的受限只读查询。调用方只能传递控制面已经归一化的参数；处理面异常必须向上抛出，
     * 从而避免把“图服务不可用”伪装成“没有关系路径”。
     */
    public Map<String, Object> declaredGraphQuery(Map<String, Object> normalizedRequest) {
        if (normalizedRequest == null || normalizedRequest.isEmpty()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "declared graph query request is required");
        }
        Map<String, Object> request = buildBasePayload();
        request.putAll(normalizedRequest);
        LOGGER.info("【Python网关】声明图查询请求 | trace_id={} | payload={}",
                request.get("trace_id"), request);
        return post(DECLARED_GRAPH_QUERY_PATH, request);
    }

    /**
     * 自动抽取图的受限只读查询。参数由控制面归一化；处理面异常向上抛出，
     * 以便调用方区分服务故障与无可用参考路径。
     */
    public Map<String, Object> inferredGraphQuery(Map<String, Object> normalizedRequest) {
        if (normalizedRequest == null || normalizedRequest.isEmpty()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "inferred graph query request is required");
        }
        Map<String, Object> request = buildBasePayload();
        request.putAll(normalizedRequest);
        LOGGER.info("【Python网关】自动抽取图查询请求 | trace_id={} | payload={}",
                request.get("trace_id"), request);
        return post(INFERRED_GRAPH_QUERY_PATH, request);
    }

    /**
     * fire-and-forget 触发 Python 执行评测任务。
     * 将 task_code + 用例列表发给 Python，Python 后台异步执行完成后回调 Java /internal/rag/eval/callback。
     *
     * @param taskCode  评测任务编码
     * @param datasetId 数据集 ID
     * @param kbId      评测目标知识库 ID
     * @param evalConfig 评测参数配置 JSON 字符串
     * @param cases     用例列表（已转换为 Map）
     */
    public void evalExecute(String taskCode, Long datasetId, Long kbId,
                            String evalConfig, List<Map<String, Object>> cases) {
        Map<String, Object> request = buildBasePayload();
        request.put("task_code", taskCode);
        if (datasetId != null) {
            request.put("dataset_id", datasetId);
        }
        if (kbId != null) {
            request.put("kb_id", kbId);
        }
        if (evalConfig != null && !evalConfig.isBlank()) {
            request.put("eval_config", evalConfig);
        }
        request.put("cases", cases != null ? cases : Collections.emptyList());
        try {
            post(EVAL_EXECUTE_PATH, request);
            LOGGER.info("【评测触发】已发送到 Python | taskCode={} | cases={}", taskCode, cases != null ? cases.size() : 0);
        } catch (RuntimeException e) {
            LOGGER.warn("【评测触发】Python eval_execute 调用失败 | taskCode={}", taskCode, e);
        }
    }

    /**
     * fire-and-forget 触发 Python 执行参数微调实验任务（评测设计文档 §10）。
     * Python 后台搜索完成后回调 Java /internal/rag/tuning/callback。
     *
     * @param taskCode    微调任务编码（TUNE-xxx）
     * @param datasetId   数据集 ID
     * @param kbId        目标知识库 ID
     * @param searchSpace 参数搜索空间 JSON 字符串
     * @param nTrials     搜索试验次数
     * @param cases       用例列表（已转换为 Map）
     */
    public void tuningExecute(String taskCode, Long datasetId, Long kbId,
                              String searchSpace, int nTrials,
                              List<Map<String, Object>> cases) {
        Map<String, Object> request = buildBasePayload();
        request.put("task_code", taskCode);
        if (datasetId != null) {
            request.put("dataset_id", datasetId);
        }
        if (kbId != null) {
            request.put("kb_id", kbId);
        }
        request.put("search_space", searchSpace);
        request.put("n_trials", nTrials);
        request.put("cases", cases != null ? cases : Collections.emptyList());
        try {
            post(TUNING_EXECUTE_PATH, request);
            LOGGER.info("【微调触发】已发送到 Python | taskCode={} | nTrials={} | cases={}",
                    taskCode, nTrials, cases != null ? cases.size() : 0);
        } catch (RuntimeException e) {
            LOGGER.warn("【微调触发】Python tuning_execute 调用失败 | taskCode={}", taskCode, e);
        }
    }

    /**
     * 调用 Python 导入预览接口，返回受控预览报告。
     *
     * <p>预览失败不阻断主流程，调用方按 failed/blocked 状态提示用户调整后重试。</p>
     *
     * @return 预览报告 map，含 resultSummary；失败时含 errorCode/errorSummary
     */
    public Map<String, Object> previewImport(Map<String, Object> previewPayload) {
        Map<String, Object> request = buildBasePayload();
        request.putAll(previewPayload);
        try {
            return post(PREVIEW_IMPORT_PATH, request);
        } catch (RuntimeException e) {
            LOGGER.warn("Python preview import call failed", e);
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("accepted", false);
            fallback.put("error_code", "PREVIEW_SERVICE_UNAVAILABLE");
            fallback.put("error_summary", "预览服务不可用");
            return fallback;
        }
    }

    /**
     * 一致性巡检：调 Python reconcile/single API 做实打实的 MySQL vs ES vs Qdrant 计数对比。
     *
     * @param itemId 知识对象 ID
     * @return 三方计数字典 {mysql_chunks, opensearch_docs, qdrant_points, consistent}
     */
    public Map<String, Object> reconcileSingleItem(Long itemId) {
        String traceId = "reconcile-" + itemId + "-" + System.currentTimeMillis();
        try {
            Map<String, Object> requestBody = new LinkedHashMap<String, Object>();
            requestBody.put("trace_id", traceId);
            requestBody.put("item_id", String.valueOf(itemId));
            return post(RECONCILE_SINGLE_PATH, requestBody);
        } catch (Exception e) {
            LOGGER.warn("Python reconcileSingle call failed for itemId={}", itemId, e);
            return null;
        }
    }

    /**
     * 按 item_id 删除 Neo4j 图数据（含孤儿实体向量）。
     *
     * <p>供对账调度器兜底调用：Neo4j 图清理失败写入补偿记录后，定时扫描并同步重放删除。</p>
     *
     * @param itemId 知识对象 ID
     * @return 删除结果 {item_id, deleted_chunks, orphan_entities_deleted}
     */
    public Map<String, Object> deleteGraphByItem(Long itemId) {
        String traceId = "graph-delete-" + itemId + "-" + System.currentTimeMillis();
        Map<String, Object> requestBody = new LinkedHashMap<String, Object>();
        requestBody.put("trace_id", traceId);
        requestBody.put("item_id", String.valueOf(itemId));
        return post(GRAPH_DELETE_BY_ITEM_PATH, requestBody);
    }

    /**
     * 按 chunk_ids 删除 Neo4j 图数据（单分块精确删除补偿）。
     *
     * <p>供对账调度器兜底调用：单分块删除图清理失败写入补偿记录后，
     * 定时扫描并同步重放精确范围删除，避免按 item_id 过度删除同文档其他分块。</p>
     *
     * @param chunkIds 待删除的 chunk_id 列表
     * @return 删除结果 {deleted_chunks, orphan_entities_deleted}
     */
    public Map<String, Object> deleteGraphByChunkIds(List<String> chunkIds) {
        String traceId = "graph-delete-chunks-" + System.currentTimeMillis();
        Map<String, Object> requestBody = new LinkedHashMap<String, Object>();
        requestBody.put("trace_id", traceId);
        requestBody.put("chunk_ids", chunkIds);
        return post(GRAPH_DELETE_BY_CHUNK_IDS_PATH, requestBody);
    }
}
