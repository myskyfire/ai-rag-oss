package com.airag.domain.search.service;

import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.port.LexicalStore;
import com.airag.domain.search.port.VectorStore;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.observability.AgentObservability;
import com.airag.infrastructure.observability.GenAiSpan;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import cn.hutool.json.JSONUtil;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import com.huaban.analysis.jieba.JiebaSegmenter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 检索编排服务。
 *
 * <p>设计依据：{@code RAG检索与问答链路详细设计文档.md}、{@code RAG索引与检索底座配置设计文档.md}</p>
 *
 * <p>一期检索主链路（按设计文档冻结）：
 * <ol>
 *   <li>query rewrite → Python（可选，失败回退原始 query）</li>
 *   <li>多路召回 → Java 直查 Qdrant + OpenSearch</li>
 *   <li>候选合并 / 归一化 / 去重 → Java</li>
 *   <li>rerank → Python（可选，失败保留融合顺序）</li>
 * </ol>
 */
@Service
public class SearchDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchDomainService.class);

    /** 向量召回权重：控制语义相似度在多路融合中的占比 */
    @Value("${rag.search.weight-vector:0.50}")
    private double weightVector;
    /** BM25 关键词召回权重：控制精确匹配在多路融合中的占比 */
    @Value("${rag.search.weight-bm25:0.35}")
    private double weightBm25;
    /** 标题召回权重：控制标题命中在多路融合中的占比 */
    @Value("${rag.search.weight-title:0.15}")
    private double weightTitle;
    /** 实体锚定召回权重：控制 GraphRAG 实体检索在多路融合中的占比 */
    @Value("${rag.search.weight-entity:0.10}")
    private double weightEntity;
    /** 标签召回权重：控制 tag 字段独立检索在多路融合中的占比 */
    @Value("${rag.search.weight-tag:0.05}")
    private double weightTag;
    /** 多路命中奖励分：同一 chunk 被多个召回通道命中时额外加分 */
    @Value("${rag.search.multi-hit-bonus:0.05}")
    private double multiHitBonus;
    /** 检索后校正（Corrective RAG 简化版）开关：检索不足时改写 query 重检一次 */
    @Value("${rag.search.enable-corrective:false}")
    private boolean enableCorrective;
    /** 触发校正重检的融合得分阈值（最高分低于该值视为检索不足） */
    @Value("${rag.search.corrective-score-threshold:0.3}")
    private double correctiveScoreThreshold;
    /** 查询路由开关：LLM 分类 direct 时跳过检索（降本），默认关闭 */
    @Value("${rag.search.enable-router:false}")
    private boolean enableRouter;
    /** HyDE 开关：LLM 生成假设文档替代 query 做向量检索，默认关闭 */
    @Value("${rag.search.enable-hyde:false}")
    private boolean enableHyde;
    /** 多跳路由开关：命中多跳问题时优先补充子图检索，默认关闭 */
    @Value("${rag.search.enable-multihop:false}")
    private boolean enableMultihop;

    // ---- 阶段 1：查询分档路由 ----
    /** 分档总开关；关闭时一律按 L0 处理，便于回滚对照 */
    @Value("${rag.search.routing.enabled:true}")
    private boolean queryRoutingEnabled;
    /** L2 最多执行的子问题数（不含基线召回） */
    @Value("${rag.search.routing.max-subqueries:3}")
    private int maxRoutingSubQueries;
    /** L1/L2 命中排除短语时的得分惩罚系数 */
    @Value("${rag.search.routing.negative-factor:0.05}")
    private double negationNegativeFactor;
    /** L1/L2 缺少对比锚点时的得分惩罚系数 */
    @Value("${rag.search.routing.anchor-factor:0.20}")
    private double negationAnchorFactor;
    /** L1 为排干扰而扩大的召回倍数（最终仍按原 limit 截断） */
    @Value("${rag.search.routing.negation-recall-multiplier:2}")
    private int negationRecallMultiplier;

    // ── 阶段 3：代码检索模态选择（默认关闭，仅在未显式指定 searchMode 时生效）──
    @Value("${rag.search.code-routing.enabled:false}")
    private boolean codeRoutingEnabled;

    // ── L3 专家模式（证据追链，显式 opt-in + 默认关闭）──
    /** 专家模式总开关：默认关闭，关闭时 queryMode=EXPERT 退化为 L2/L0 基线 */
    @Value("${rag.search.expert.enabled:false}")
    private boolean expertEnabled;
    /** 最大追链轮次（硬上限 5） */
    @Value("${rag.search.expert.max-rounds:3}")
    private int expertMaxRounds;
    /** 单轮最大追链动作数（线索数） */
    @Value("${rag.search.expert.actions-per-round:2}")
    private int expertActionsPerRound;
    /** 墙钟超时（毫秒），超时立即降级回基线结果 */
    @Value("${rag.search.expert.timeout-ms:3000}")
    private long expertTimeoutMs;

    // ── 多路召回并行执行（对应设计文档「并行优先」时延预算）──
    /** 多路召回并行开关；关闭时退回串行执行，便于灰度回滚对照。 */
    @Value("${rag.search.recall.parallel.enabled:true}")
    private boolean parallelRecallEnabled = true;
    /** 并行召回最大线程数；固定核心线程 + 不排队，耗尽时由调用线程执行，防止并发放大打爆后端。 */
    @Value("${rag.search.recall.parallel.max-pool-size:32}")
    private int recallMaxPoolSize = 32;
    /** 单路召回超时（毫秒）；超时取消该路并降级为空结果。需小于下游客户端超时才有提前释放意义。 */
    @Value("${rag.search.recall.parallel.timeout-ms:1500}")
    private long recallTimeoutMs = 1500;
    /** L2 子问题召回超时（毫秒）；子问题内部还会并行多路召回，需高于单路超时避免误杀。 */
    @Value("${rag.search.recall.parallel.l2-timeout-ms:3000}")
    private long l2RecallTimeoutMs = 3000;

    /** 懒加载的有界召回线程池；单测直接 new 时也能工作，不依赖 Spring bean。 */
    private volatile ThreadPoolExecutor recallExecutor;

    /** 动态配置服务（可选）：页面可实时调整召回线程池大小，单测未注入时回退静态 @Value 配置。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.system.DynamicConfigService dynamicConfigService;

    /** 解析当前生效的召回线程池最大线程数：动态配置优先（范围 1~128），否则用静态配置。 */
    private int resolveRecallMaxPoolSize() {
        int configured = recallMaxPoolSize;
        if (dynamicConfigService != null) {
            int dynamic = dynamicConfigService.getIntSwitch(
                com.airag.application.system.DynamicConfigCatalogService.SWITCH_SEARCH_RECALL_MAX_POOL_SIZE,
                recallMaxPoolSize);
            if (dynamic >= com.airag.application.system.DynamicConfigCatalogService.SEARCH_RECALL_MAX_POOL_SIZE_MIN
                && dynamic <= com.airag.application.system.DynamicConfigCatalogService.SEARCH_RECALL_MAX_POOL_SIZE_MAX) {
                configured = dynamic;
            }
        }
        return Math.max(2, configured);
    }

    private ThreadPoolExecutor recallExecutor() {
        int targetPoolSize = resolveRecallMaxPoolSize();
        ThreadPoolExecutor executor = recallExecutor;
        if (executor != null && !executor.isShutdown()) {
            if (executor.getMaximumPoolSize() != targetPoolSize) {
                resizeRecallExecutor(executor, targetPoolSize);
            }
            return executor;
        }
        synchronized (this) {
            executor = recallExecutor;
            if (executor == null || executor.isShutdown()) {
                AtomicInteger seq = new AtomicInteger();
                ThreadFactory factory = runnable -> {
                    Thread thread = new Thread(runnable, "rag-recall-" + seq.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                };
                // core=maxPoolSize 让每次提交都直接建线程（不走 SynchronousQueue.offer 时序分支）；
                // allowCoreThreadTimeOut 保证空闲 60s 后回收，不会常驻线程。
                executor = new ThreadPoolExecutor(targetPoolSize, targetPoolSize, 60L, TimeUnit.SECONDS,
                    new SynchronousQueue<>(), factory,
                    new ThreadPoolExecutor.CallerRunsPolicy());
                executor.allowCoreThreadTimeOut(true);
                recallExecutor = executor;
            } else if (executor.getMaximumPoolSize() != targetPoolSize) {
                resizeRecallExecutor(executor, targetPoolSize);
            }
        }
        return executor;
    }

    /** 线程池动态扩缩容：保持 core == max，遵守 core<=max 约束（扩容先 max 后 core，缩容先 core 后 max）。 */
    private void resizeRecallExecutor(ThreadPoolExecutor executor, int targetPoolSize) {
        synchronized (executor) {
            try {
                if (executor.getMaximumPoolSize() == targetPoolSize && executor.getCorePoolSize() == targetPoolSize) {
                    return;
                }
                if (targetPoolSize > executor.getMaximumPoolSize()) {
                    executor.setMaximumPoolSize(targetPoolSize);
                    executor.setCorePoolSize(targetPoolSize);
                } else {
                    executor.setCorePoolSize(targetPoolSize);
                    executor.setMaximumPoolSize(targetPoolSize);
                }
                LOGGER.info("【Java多路召回】并行线程池已动态调整 | size={}", targetPoolSize);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("【Java多路召回】并行线程池动态调整失败 | target={} err={}", targetPoolSize, e.getMessage());
            }
        }
    }

    @PreDestroy
    public void shutdownRecallExecutor() {
        ThreadPoolExecutor executor = recallExecutor;
        if (executor != null) {
            executor.shutdownNow();
            recallExecutor = null;
        }
    }

    /** 无状态规则路由器；不注入 bean，避免破坏既有构造签名 */
    private final QueryRouteResolver queryRouteResolver = new QueryRouteResolver();

    /** E1/E3：权威度排序加权工具（无状态，默认实例；Spring 存在同名 bean 时自动注入）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AuthorityWeighting authorityWeighting = new AuthorityWeighting();

    // ---- 权威源分层裁决（默认关闭，保持既有检索行为不变）----
    /** 权威源裁决总开关：同源副本去重 + 近分权威破局 + 每源配额。 */
    @Value("${rag.search.authority-arbitration.enabled:false}")
    private boolean authorityArbitrationEnabled;
    /** 语义分差不超过该值时才允许权威度破局。 */
    @Value("${rag.search.authority-arbitration.tie-delta:0.05}")
    private double authorityTieDelta;
    /** 权威度差达到该门槛才触发上浮。 */
    @Value("${rag.search.authority-arbitration.min-gap:0.20}")
    private double authorityMinGap;
    /** 单一来源在结果中的最大条数（0=不限）。 */
    @Value("${rag.search.authority-arbitration.max-per-source:0}")
    private int authorityMaxPerSource;

    // ---- 查询懒触发知识维护工单（默认关闭，纯旁路 fail-soft）----
    /** 工单总开关：命中新鲜度到期或冲突线索时按需开单，不做定时全量扫描。 */
    @Value("${rag.governance.ticket.enabled:false}")
    private boolean maintenanceTicketEnabled;
    /** 是否对 AGING（临近到期）也开单；false 时只对 STALE 开单。 */
    @Value("${rag.governance.ticket.on-aging:true}")
    private boolean maintenanceTicketOnAging;
    /** 冲突断言判定允许的最大权威度差（同级权威才判冲突）。 */
    @Value("${rag.governance.ticket.conflict-authority-gap:0.15}")
    private double maintenanceConflictAuthorityGap;
    /** 单轮检索最多产生的维护信号条数。 */
    @Value("${rag.governance.ticket.max-signals:10}")
    private int maintenanceMaxSignals;

    /** 知识维护信号出口（扩展点）：未注册实现时信号被忽略，检索行为不变。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.domain.search.port.KnowledgeMaintenanceSink knowledgeMaintenanceSink;

    /** LLM 明文配置解析（HyDE / route / multihop）；单测未注入时返回 null 由 Python 保守降级。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LlmModelConfigResolver llmModelConfigResolver;

    /** G3 检索诊断节点：默认关闭，开启后把各阶段只读统计写到 rag.retrieval span。 */
    @org.springframework.beans.factory.annotation.Value("${rag.observability.diagnostics-enabled:false}")
    private boolean diagnosticsEnabled;

    /** G3 诊断预览条数（top-N itemId:score，不落正文）。 */
    @org.springframework.beans.factory.annotation.Value("${rag.observability.diagnostics-top-n:25}")
    private int diagnosticsTopN = 25;

    private final LexicalStore lexicalStore;
    private final VectorStore vectorStore;
    private final PythonServiceGateway pythonServiceGateway;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;
    private final AgentObservability observability;

    /** 兼容既有单测的构造入口：不注入观测门面时用 no-op 实例（字段默认 false）。 */
    public SearchDomainService(LexicalStore lexicalStore,
                               VectorStore vectorStore,
                               PythonServiceGateway pythonServiceGateway,
                               KnowledgeItemRepository knowledgeItemRepository,
                               KnowledgeBaseRepository knowledgeBaseRepository,
                               ModelDomainService modelDomainService,
                               ApiKeyResolver apiKeyResolver) {
        this(lexicalStore, vectorStore, pythonServiceGateway, knowledgeItemRepository,
            knowledgeBaseRepository, modelDomainService, apiKeyResolver, new AgentObservability());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SearchDomainService(LexicalStore lexicalStore,
                               VectorStore vectorStore,
                               PythonServiceGateway pythonServiceGateway,
                               KnowledgeItemRepository knowledgeItemRepository,
                               KnowledgeBaseRepository knowledgeBaseRepository,
                               ModelDomainService modelDomainService,
                               ApiKeyResolver apiKeyResolver,
                               AgentObservability observability) {
        this.lexicalStore = lexicalStore;
        this.vectorStore = vectorStore;
        this.pythonServiceGateway = pythonServiceGateway;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
        this.observability = observability;
    }

    /**
     * 执行检索链路：query rewrite → 多路召回 → rerank → 排序 → 结果视图转换。
     *
     * @param request 检索请求 (searchMode: hybrid(default) / vector / keyword / title_tag)
     * @return 检索响应
     */
    public SearchResponse search(SearchRequest request) {
        if (request.getRelationshipExpansion() != null) {
            request.getRelationshipExpansion().validate();
        }
        QueryRouteResolver.Decision decision = resolveDecision(request);
        GenAiSpan span = observability.start("rag.retrieval", "INTERNAL", null)
            .attr("gen_ai.operation.name", "retrieval")
            .attr("rag.search.mode", request.getSearchMode() == null ? "hybrid" : request.getSearchMode())
            .attr("rag.search.kb_count", request.getKnowledgeBaseIds() == null
                ? 0 : request.getKnowledgeBaseIds().size())
            .attr("rag.query.route", decision.tier() == QueryRouteResolver.Tier.L3
                ? "EXPERT" : decision.tier().name())
            .attr("rag.query.route_reason", decision.reason());
        if (observability.captureContent() && request.getQuery() != null) {
            span.attr("gen_ai.prompt", request.getQuery().length() > 500
                ? request.getQuery().substring(0, 500) : request.getQuery());
        }
        try {
            SearchResponse response = doSearch(request, decision, span);
            if (response != null) {
                // L3 对外回传 EXPERT（与 queryMode 取值一致），其余档位回传档位名
                response.setQueryRoute(decision.tier() == QueryRouteResolver.Tier.L3
                    ? "EXPERT" : decision.tier().name());
                response.setRouteReason(decision.reason());
                if (codeRoutingEnabled && request.getSearchMode() == null) {
                    CodeQueryRouter.Shape shape = CodeQueryRouter.detect(request.getQuery());
                    response.setRouteReason(response.getRouteReason() + "|code:"
                            + shape.name() + "->" + CodeQueryRouter.resolveSearchMode(request.getQuery()));
                }
            }
            span.attr("rag.retrieval.hits", response == null || response.getHits() == null
                ? 0 : response.getHits().size());
            observability.finish(span);
            return response;
        } catch (RuntimeException e) {
            observability.fail(span, "RETRIEVAL_ERROR");
            throw e;
        }
    }

    private QueryRouteResolver.Decision resolveDecision(SearchRequest request) {
        if (!queryRoutingEnabled) {
            return QueryRouteResolver.resolve(request.getQuery(), "L0");
        }
        return QueryRouteResolver.resolve(request.getQuery(), request.getQueryMode());
    }

    private SearchResponse doSearch(SearchRequest request, QueryRouteResolver.Decision decision, GenAiSpan retrievalSpan) {
        long tStart = System.currentTimeMillis();
        long tRoute = 0, tRewrite = 0, tHyde = 0, tRecall = 0, tRerank = 0, tFresh = 0, tCtx = 0, tSort = 0;
        // P1 新增：参数验证
        validateRequestParameters(request);

        // 查询路由（可选开关）：LLM 分类 direct 时跳过检索，降本降噪
        if (enableRouter) {
            long r0 = System.currentTimeMillis();
            try {
                PythonServiceGateway.RouteResult route = pythonServiceGateway.routeQuery(
                        request.getQuery(), resolveLlmModelConfig(request.getKnowledgeBaseIds()));
                if (route.isDirect()) {
                    LOGGER.info("【查询路由】direct 跳过检索 | query={} | reason={}",
                            request.getQuery(), route.getReason());
                    return new SearchResponse(request.getQuery(), 0, Collections.emptyList());
                }
            } catch (RuntimeException e) {
                LOGGER.warn("【查询路由】分类失败，回退正常检索 | query={}", request.getQuery(), e);
            } finally {
                tRoute = System.currentTimeMillis() - r0;
            }
        }

        // v1.7 新增：解析检索意图预设（显式参数优先于预设）
        SearchIntentPreset intentPreset = SearchIntentPreset.fromName(request.getSearchIntent());

        long r1 = System.currentTimeMillis();
        String effectiveQuery = resolveEffectiveQuery(request);
        String embeddingQuery = resolveEmbeddingQuery(request, effectiveQuery);
        tRewrite = System.currentTimeMillis() - r1;
        // HyDE（可选开关）：LLM 生成假设文档替代 query 做向量检索，失败回退原 query
        if (isHydeEnabled(request)) {
            long h0 = System.currentTimeMillis();
            Map<String, Object> llmConfig = resolveLlmModelConfig(request.getKnowledgeBaseIds());
            String hydeDoc = pythonServiceGateway.hyde(effectiveQuery, llmConfig);
            if (hydeDoc != null && !hydeDoc.isBlank()) {
                LOGGER.info("【HyDE】使用假设文档做向量检索 | len={}", hydeDoc.length());
                embeddingQuery = hydeDoc;
            }
            tHyde = System.currentTimeMillis() - h0;
        }
        String searchMode = request.getSearchMode() == null
                ? (intentPreset != null ? intentPreset.searchMode : "hybrid")
                : request.getSearchMode();
        // 阶段 3：代码查询按形态选路；显式 searchMode / 意图预设优先，不覆盖调用方决定
        if (codeRoutingEnabled && request.getSearchMode() == null && intentPreset == null) {
            CodeQueryRouter.Shape shape = CodeQueryRouter.detect(effectiveQuery);
            String routed = CodeQueryRouter.resolveSearchMode(effectiveQuery);
            retrievalSpan.attr("rag.search.code_shape", shape.name());
            retrievalSpan.attr("rag.search.code_route", routed);
            if (!routed.equalsIgnoreCase(searchMode)) {
                if ("keyword".equalsIgnoreCase(routed)) {
                    effectiveQuery = CodeQueryRouter.normalizeForKeyword(effectiveQuery);
                }
                LOGGER.info("【代码检索选路】shape={} | {} -> {} | query={}",
                        shape, searchMode, routed, effectiveQuery);
                searchMode = routed;
            }
        }
        int topK = request.getLimit() == null ? 20 : request.getLimit();
        // L1 否定类查询先多召回一档，再按对比锚点/排除词压制干扰；最终仍按原 limit 截断。
        int recallTopK = decision.negation()
                ? Math.min(topK * Math.max(1, negationRecallMultiplier), 30)
                : topK;
        boolean needRerank = request.getNeedRerank() != null
                ? request.getNeedRerank()
                : (intentPreset == null || intentPreset.needRerank);
        List<Long> kbIds = request.getKnowledgeBaseIds();

        // v1.7：应用意图预设的权重和召回参数（显式参数优先）
        double effectiveWeightVector = request.getVectorWeight() != null
                ? request.getVectorWeight() : weightVector;
        double effectiveWeightBm25 = request.getBm25Weight() != null
                ? request.getBm25Weight() : weightBm25;
        double effectiveWeightTitle = request.getTitleWeight() != null
                ? request.getTitleWeight() : weightTitle;
        double effectiveWeightEntity = request.getEntityWeight() != null
                ? request.getEntityWeight() : weightEntity;
        double effectiveWeightTag = request.getTagWeight() != null
                ? request.getTagWeight() : weightTag;
        double effectiveMultiHitBonus = multiHitBonus;
        if (intentPreset != null) {
            // 仅当未显式设置时才使用预设值
            if (request.getVectorWeight() == null) effectiveWeightVector = intentPreset.weightVector;
            if (request.getBm25Weight() == null) effectiveWeightBm25 = intentPreset.weightBm25;
            if (request.getTitleWeight() == null) effectiveWeightTitle = intentPreset.weightTitle;
            if (request.getEntityWeight() == null) effectiveWeightEntity = intentPreset.weightEntity;
            if (request.getTagWeight() == null) effectiveWeightTag = intentPreset.weightTag;
            effectiveMultiHitBonus = intentPreset.multiHitBonus;
            LOGGER.info("【检索意图】预设={} | mode={} | rerank={} | wV={} wB={} wT={} wE={} wTag={}",
                    intentPreset.name(), searchMode, needRerank,
                    effectiveWeightVector, effectiveWeightBm25, effectiveWeightTitle, effectiveWeightEntity,
                    effectiveWeightTag);
        }

        List<SearchHitVO> hits;

        long rc0 = System.currentTimeMillis();
        // keyword 模式：单一 BM25 检索，保持最快路径
        if ("keyword".equalsIgnoreCase(searchMode)) {
            hits = lexicalStore.searchByQuery(request, effectiveQuery);
            // BM25 原始分数可能远超 1.0，需要归一化到 [0,1] 以便前端正确展示百分比
            normalizeScores(hits);
        } else {
            // vector / hybrid / title_tag → Java 多路召回
            // v1.3 新增：传递 filters 和 exclude 参数
            // v1.7 新增：传递意图预设的召回参数
            hits = multiRecallInJava(effectiveQuery, embeddingQuery, kbIds, request.getItemIds(), searchMode, recallTopK,
                    request.getFilters(), request.getExclude(),
                    intentPreset, effectiveWeightVector, effectiveWeightBm25, effectiveWeightTitle,
                    effectiveWeightEntity, effectiveWeightTag, effectiveMultiHitBonus, request.getFusionStrategy());
        }
        tRecall = System.currentTimeMillis() - rc0;

        // 限定文档时关系服务尚未支持服务端 itemId 约束，跳过关系候选以避免混入范围外内容。
        boolean hasItemScope = request.getItemIds() != null && !request.getItemIds().isEmpty();
        if (!hasItemScope) {
            hits = appendRelationshipCandidates(request, hits, kbIds);
        }

        // 多跳路由（可选开关）：命中多跳问题时补充子图检索的关联分块。
        // 图谱子图接口暂不支持 filters/exclude 语义，存在筛选/排除时禁用补充，
        // 避免把本应被过滤的内容混入结果（数据越界风险）。
        boolean hasFiltersOrExclude = (request.getFilters() != null && !request.getFilters().isEmpty())
                || (request.getExclude() != null && !request.getExclude().isEmpty());
        if (enableMultihop && !hasFiltersOrExclude && !hasItemScope && kbIds != null && !kbIds.isEmpty()
                && isGraphEnabledForKbs(kbIds)
                && pythonServiceGateway.isMultiHop(effectiveQuery, resolveLlmModelConfig(kbIds))) {
            hits = appendSubgraphCandidates(hits, effectiveQuery, kbIds, topK);
        }

        // 检索后校正（Corrective RAG 简化版）：检索不足时改写 query 重检一次
        if (enableCorrective && isRecallInsufficient(hits)) {
            hits = correctiveRecheck(request, hits, effectiveQuery, kbIds, searchMode, recallTopK,
                    intentPreset, effectiveWeightVector, effectiveWeightBm25, effectiveWeightTitle,
                    effectiveWeightEntity, effectiveWeightTag, effectiveMultiHitBonus);
        }

        // 阶段 1：L2 agentic 多跳。规则拆分 + 有界轮次 + RRF 融合，不引入额外 LLM 调用。
        // L3 专家模式以 L2 多跳结果为基线，再在其上做证据追链。
        if ((decision.tier() == QueryRouteResolver.Tier.L2 || decision.tier() == QueryRouteResolver.Tier.L3)
                && decision.subQueries().size() >= 2) {
            long ag0 = System.currentTimeMillis();
            hits = expandByAgenticSubQueries(request, hits, decision, searchMode, recallTopK,
                    intentPreset, effectiveWeightVector, effectiveWeightBm25, effectiveWeightTitle,
                    effectiveWeightEntity, effectiveWeightTag, effectiveMultiHitBonus);
            tRoute += System.currentTimeMillis() - ag0;
        }

        // L3 专家模式：证据追链（显式 opt-in + 默认关闭）。开关关闭时行为与既有档位一致。
        // 追链走 multiRecallInJava（天然带 KB 权限过滤），全程墙钟超时 + 轮次预算熔断，
        // 任一步失败保留当前证据降级返回，不把专家模式变成查询故障。
        if (decision.tier() == QueryRouteResolver.Tier.L3 && expertEnabled) {
            long ex0 = System.currentTimeMillis();
            hits = expandByExpertEvidenceChain(request, hits, decision, effectiveQuery, searchMode,
                    recallTopK, intentPreset, effectiveWeightVector, effectiveWeightBm25,
                    effectiveWeightTitle, effectiveWeightEntity, effectiveWeightTag, effectiveMultiHitBonus);
            tRoute += System.currentTimeMillis() - ex0;
        }

        // 阶段 1：否定/排除类查询的零成本排干扰。扩大召回后按对比锚点和排除词降权，再由末尾统一截断。
        if (decision.negation()) {
            hits = suppressNegationHits(hits, decision);
        }

        if (needRerank) {
            long rr0 = System.currentTimeMillis();
            hits = rerankHits(effectiveQuery, hits, kbIds);
            tRerank = System.currentTimeMillis() - rr0;
        }

        // v1.6 新增：知识新鲜度衰减计算（preset 优先 → 显式参数覆盖）
        long f0 = System.currentTimeMillis();
        hits = applyFreshnessDecay(hits, request.getFreshnessPreset(), request.getMinFreshness());
        tFresh = System.currentTimeMillis() - f0;

        // 权威源分层裁决（默认关闭；显式 sortBy 时尊重调用方排序，不干预）
        if (authorityArbitrationEnabled
                && (request.getSortBy() == null || request.getSortBy().isEmpty())) {
            long a0 = System.currentTimeMillis();
            hits = applyAuthorityArbitration(hits);
            LOGGER.debug("【权威裁决】耗时={}ms | hits={}", System.currentTimeMillis() - a0, hits.size());
        }

        // v1.7 新增：分块上下文窗口扩展
        long c0 = System.currentTimeMillis();
        hits = applyContextWindow(hits, request.getContextWindow());
        tCtx = System.currentTimeMillis() - c0;

        // P2 新增：排序处理
        long s0 = System.currentTimeMillis();
        if (request.getSortBy() != null && !request.getSortBy().isEmpty()) {
            hits = applySortBy(hits, request.getSortBy());
        }
        tSort = System.currentTimeMillis() - s0;

        // P1 新增：结果视图转换（扩展属性、元数据）
        hits = applyResultView(hits, request.getResultView(), request.getReturnFields());

        // 所有增强（关系/多跳）、rerank、新鲜度、上下文扩展、排序处理完成后统一截断，
        // 保证最终返回条数不突破调用方设定的 limit。
        hits = truncateToTopK(hits, topK);

        // 兜底：向量通道(Qdrant)历史点 payload 无 item_title，hit.itemTitle 为 null；
        // 用最终命中里的 itemId 批量反查 kb_item.title 回填，仅补 null，一次查询。
        backfillItemTitles(hits);
        // Level 0 元数据前缀：复用既有标题路径/文件名/页码，不产生 LLM 调用
        applyContextLabels(hits);

        // 查询懒触发知识维护工单（默认关闭，纯旁路；异常降级不影响检索结果）
        if (maintenanceTicketEnabled) {
            reportMaintenanceSignals(hits);
        }

        LOGGER.info("【检索耗时】traceId={} route={}ms rewrite={}ms hyde={}ms recall={}ms rerank={}ms fresh={}ms ctx={}ms sort={}ms total={}ms hits={}",
                com.airag.common.trace.TraceIdHolder.getOrCreate(),
                tRoute, tRewrite, tHyde, tRecall, tRerank, tFresh, tCtx, tSort,
                System.currentTimeMillis() - tStart, hits.size());

        // G3 检索诊断节点：只读统计写到当前 rag.retrieval span，不额外发起检索/模型调用。
        // 采样展示 top-N 的 itemId:score（默认 25），不落 chunk 正文（低敏约束）。
        if (diagnosticsEnabled) {
            attachRetrievalDiagnostics(retrievalSpan, tRoute, tRewrite, tRecall, tRerank, tFresh, tCtx, tSort, hits);
        }

        return new SearchResponse(effectiveQuery, hits.size(), hits);
    }

    /**
     * G3 检索诊断节点（只读统计）：把各阶段耗时、是否重排、结果池 top-N 写进当前 span。
     *
     * <p>严格只读：不触发任何额外检索或模型调用；top-N 只记 itemId:score，不落 chunk 正文。
     * 当前 span 由 {@code observability.current()} 取得（doSearch 执行时 rag.retrieval 在栈顶）。</p>
     */
    private void attachRetrievalDiagnostics(GenAiSpan span, long tRoute, long tRewrite, long tRecall,
                                            long tRerank, long tFresh, long tCtx, long tSort,
                                            List<SearchHitVO> hits) {
        if (span == null || !span.isEnabled()) {
            return;
        }
        try {
            span.attr("rag.diag.route_ms", tRoute)
                .attr("rag.diag.rewrite_ms", tRewrite)
                .attr("rag.diag.recall_ms", tRecall)
                .attr("rag.diag.rerank_ms", tRerank)
                .attr("rag.diag.freshness_ms", tFresh)
                .attr("rag.diag.context_ms", tCtx)
                .attr("rag.diag.sort_ms", tSort)
                .attr("rag.diag.result_pool_size", hits == null ? 0 : hits.size());
            span.attr("rag.diag.topn_id_score", formatDiagnosticsPreview(hits, diagnosticsTopN));
        } catch (RuntimeException e) {
            LOGGER.debug("retrieval diagnostics attach failed | reason={}", e.getMessage());
        }
    }

    /** G3：top-N 的 itemId:score 预览（只读，不含 chunk 正文），包级可见便于单测。 */
    static String formatDiagnosticsPreview(List<SearchHitVO> hits, int topN) {
        int n = Math.max(0, Math.min(topN, hits == null ? 0 : hits.size()));
        StringBuilder preview = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) preview.append(',');
            SearchHitVO h = hits.get(i);
            preview.append(h.getItemId()).append(':')
                .append(h.getScore() == null ? "0" : String.format(java.util.Locale.ROOT, "%.4f", h.getScore()));
        }
        return preview.toString();
    }

    /**
     * 最终结果统一截断到 topK，避免关系/多跳增强候选突破调用方 limit。
     */
    static List<SearchHitVO> truncateToTopK(List<SearchHitVO> hits, int topK) {
        if (hits == null || topK <= 0 || hits.size() <= topK) {
            return hits;
        }
        return new ArrayList<>(hits.subList(0, topK));
    }

    /**
     * 回填命中结果里缺失的文档标题。
     *
     * <p>背景：Qdrant 向量通道历史点的 payload 未写入 item_title，
     * 而 ES/BM25 通道有该字段；融合后若向量路命中在前，hit.itemTitle 会为 null，
     * 前端结果卡片文档名空白。此处按最终命中的 itemId 批量反查 kb_item.title，
     * 只补 null（不覆盖已有值），一次查询，兼容历史点与其他来源候选。
     */
    void backfillItemTitles(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return;
        }
        Set<Long> missingIds = new HashSet<>();
        for (SearchHitVO hit : hits) {
            if (hit.getItemTitle() != null && !hit.getItemTitle().isBlank()) {
                continue;
            }
            String rawId = hit.getItemId();
            if (rawId == null || rawId.isBlank()) {
                continue;
            }
            try {
                missingIds.add(Long.valueOf(rawId));
            } catch (NumberFormatException ignored) {
                // 非数字 itemId（如历史文本 id）无法反查，跳过
            }
        }
        if (missingIds.isEmpty()) {
            return;
        }
        try {
            Map<Long, String> titleById = new HashMap<>();
            for (KnowledgeItemEntity item : knowledgeItemRepository.findByIds(new ArrayList<>(missingIds))) {
                if (item.getId() != null && item.getTitle() != null) {
                    titleById.put(item.getId(), item.getTitle());
                }
            }
            if (titleById.isEmpty()) {
                return;
            }
            for (SearchHitVO hit : hits) {
                if ((hit.getItemTitle() != null && !hit.getItemTitle().isBlank()) || hit.getItemId() == null) {
                    continue;
                }
                try {
                    String title = titleById.get(Long.valueOf(hit.getItemId()));
                    if (title != null) {
                        hit.setItemTitle(title);
                    }
                } catch (NumberFormatException ignored) {
                    // 跳过非数字 itemId
                }
            }
        } catch (Exception e) {
            LOGGER.warn("【检索】回填 itemTitle 失败，保留原值: {}", e.getMessage());
        }
    }

    // ---- 阶段 1：查询分档增强 ----

    /**
     * L2 agentic 多跳：把显式并列问句拆成 2-3 个子问题，并行召回后按子问题顺序做 RRF 融合。
     *
     * <p>硬约束：最多 {@code maxRoutingSubQueries} 个子问题；每个子问题独立超时/异常隔离，
     * 失败降级为空结果，不把多跳增强变成查询故障（fail-safe）。</p>
     */
    private List<SearchHitVO> expandByAgenticSubQueries(SearchRequest request,
                                                         List<SearchHitVO> baseline,
                                                         QueryRouteResolver.Decision decision,
                                                         String searchMode,
                                                         int topK,
                                                         SearchIntentPreset intentPreset,
                                                         double wVector, double wBm25, double wTitle,
                                                         double wEntity, double wTag, double mhBonus) {
        if (baseline == null || baseline.isEmpty()) {
            return baseline == null ? Collections.emptyList() : baseline;
        }
        List<Long> kbIds = request.getKnowledgeBaseIds();
        List<List<SearchHitVO>> rounds = new ArrayList<>();
        rounds.add(baseline);
        Set<String> seen = new LinkedHashSet<>();
        for (SearchHitVO hit : baseline) {
            seen.add(hitKey(hit));
        }
        int budget = Math.min(Math.max(0, maxRoutingSubQueries), decision.subQueries().size());
        List<RecallTask> tasks = new ArrayList<>(budget);
        for (int i = 0; i < budget; i++) {
            String subQuery = decision.subQueries().get(i);
            tasks.add(new RecallTask("sub-" + i, "L2子问题" + (i + 1), () ->
                multiRecallInJava(subQuery, subQuery, kbIds,
                    request.getItemIds(), searchMode, topK, request.getFilters(), request.getExclude(),
                    intentPreset, wVector, wBm25, wTitle, wEntity, wTag, mhBonus, request.getFusionStrategy())));
        }
        if (budget > 0) {
            // 所有子问题一次性提交，按声明顺序归位后与基线一起做 RRF 融合；
            // 复用多路召回的有界线程池、单路超时与异常隔离，避免逐个子问题串行累加时延。
            Map<String, List<SearchHitVO>> subResults = runRecallTasks(tasks, l2RecallTimeoutMs);
            int totalAdded = 0;
            for (int i = 0; i < budget; i++) {
                List<SearchHitVO> subHits = subResults.getOrDefault("sub-" + i, Collections.emptyList());
                int added = 0;
                for (SearchHitVO hit : subHits) {
                    if (seen.add(hitKey(hit))) {
                        added++;
                    }
                }
                totalAdded += added;
                rounds.add(subHits);
                LOGGER.info("【分档路由】L2 子问题召回 | round={}/{} | sub={} | hits={} | new={}",
                        i + 1, budget, decision.subQueries().get(i), subHits.size(), added);
            }
            LOGGER.info("【分档路由】L2 子问题并行召回完成 | rounds={} | new={}", budget, totalAdded);
        }
        return rrfMerge(rounds, Math.max(topK * 2, 12));
    }

    /**
     * L3 专家模式证据追链（规则驱动，无 LLM 依赖，显式 opt-in）。
     *
     * <p>以基线/L2 结果为证据池，按三个原子动作迭代找新证据：</p>
     * <ul>
     *   <li>{@code follow_reference}：从命中 snippet 抽引用线索（书名号/[[wiki]]/sourceRef/见X文档），
     *       作为定向 query 再召回一轮；</li>
     *   <li>{@code expand_context}：把命中项的子问题作为邻块线索召回（复用 subQueries）；</li>
     *   <li>{@code verify_source}：query 中精确项（数字/标识符）原文已在 snippet 则无需追，
     *       否则以精确项做定向召回核验。</li>
     * </ul>
     *
     * <p>四重预算：轮次（maxRounds≤5）、单轮动作数（actionsPerRound）、墙钟超时（timeoutMs）。
     * 每个动作的召回都经 {@code multiRecallInJava} 的 KB 权限过滤，不降权；按 itemId+chunkNo
     * 去重，连续 2 轮无新证据即停；任一步异常保留当前证据返回（fail-safe）。
     * 配置见 {@code rag.search.expert.*}，设计见《RAG专家模式（Agentic证据追链检索）设计方案.md》。</p>
     */
    private List<SearchHitVO> expandByExpertEvidenceChain(SearchRequest request,
                                                          List<SearchHitVO> baseline,
                                                          QueryRouteResolver.Decision decision,
                                                          String effectiveQuery,
                                                          String searchMode, int recallTopK,
                                                          SearchIntentPreset intentPreset,
                                                          double wVector, double wBm25, double wTitle,
                                                          double wEntity, double wTag, double mhBonus) {
        if (baseline == null || baseline.isEmpty()) {
            return baseline == null ? Collections.emptyList() : baseline;
        }
        long deadline = System.currentTimeMillis() + Math.max(1L, expertTimeoutMs);
        int maxRounds = Math.min(5, Math.max(0, expertMaxRounds));
        int actionsPerRound = Math.max(0, expertActionsPerRound);
        List<Long> kbIds = request.getKnowledgeBaseIds();
        List<List<SearchHitVO>> rounds = new ArrayList<>();
        rounds.add(baseline);
        Set<String> seen = new LinkedHashSet<>();
        for (SearchHitVO hit : baseline) {
            seen.add(hitKey(hit));
        }

        // 一次性收集追链线索（零 LLM，规则抽取），按优先级排序；每轮消费不超过 actionsPerRound 条
        List<String> clues = collectExpertClues(baseline, effectiveQuery, decision.subQueries());
        int cursor = 0;
        int usedActions = 0;
        int staleRounds = 0;
        String stopReason = "budget";

        for (int round = 0; round < maxRounds && cursor < clues.size(); round++) {
            int roundActions = 0;
            int roundNew = 0;
            while (roundActions < actionsPerRound && cursor < clues.size()) {
                if (System.currentTimeMillis() >= deadline) {
                    stopReason = "timeout";
                    break;
                }
                String clue = clues.get(cursor++);
                try {
                    // 定向召回：继承原 query 的 KB 范围/过滤/排除权重，权限不降级
                    List<SearchHitVO> followHits = multiRecallInJava(clue, clue, kbIds,
                            request.getItemIds(), searchMode, recallTopK, request.getFilters(),
                            request.getExclude(), intentPreset, wVector, wBm25, wTitle, wEntity,
                            wTag, mhBonus, request.getFusionStrategy());
                    int added = 0;
                    for (SearchHitVO hit : followHits) {
                        if (seen.add(hitKey(hit))) {
                            added++;
                        }
                    }
                    rounds.add(followHits);
                    roundNew += added;
                    usedActions++;
                    roundActions++;
                    LOGGER.info("【专家模式】追链动作 | round={}/{} | action={} | clue={} | hits={} | new={}",
                            round + 1, maxRounds, usedActions, clue, followHits.size(), added);
                } catch (RuntimeException e) {
                    // 单动作失败：跳过，继续下一动作（fail-safe）
                    LOGGER.warn("【专家模式】追链动作失败，跳过 | clue={} | err={}", clue, e.getMessage());
                }
            }
            if ("timeout".equals(stopReason)) {
                break;
            }
            staleRounds = roundNew == 0 ? staleRounds + 1 : 0;
            if (staleRounds >= 2) {
                stopReason = "stale";
                break;
            }
            if (System.currentTimeMillis() >= deadline) {
                stopReason = "timeout";
                break;
            }
        }
        if (usedActions == 0) {
            stopReason = "disabled";
        }

        GenAiSpan span = observability.start("rag.expert.round", "INTERNAL", null)
            .attr("rag.expert.rounds", maxRounds)
            .attr("rag.expert.actions", usedActions)
            .attr("rag.expert.follow_count", seen.size() - baseline.size())
            .attr("rag.expert.stop_reason", stopReason);
        observability.finish(span);

        LOGGER.info("【专家模式】追链完成 | query={} | clues={} | used={} | stop={} | evidence={}",
                effectiveQuery, clues.size(), usedActions, stopReason, seen.size());
        return rrfMerge(rounds, Math.max(recallTopK * 2, 12));
    }

    /**
     * 从命中证据 + 用户 query 中抽取追链线索（Pearce 风格规则，零 LLM）。
     * 只抽真实出现的引用模式，不猜测；顺序：精确项 > 引用线索 > 子问题。
     */
    static List<String> collectExpertClues(List<SearchHitVO> baseline, String query, List<String> subQueries) {
        java.util.LinkedHashSet<String> clues = new java.util.LinkedHashSet<>();
        // 1) 用户精确项：数字编号、标识符（大写串/含下划线），用于 verify_source。
        //    最多 3 条，避免查询里大量标识符占满 8 条线索导致引用线索被饿死。
        if (query != null) {
            java.util.regex.Matcher exact = Pattern.compile(
                    "[A-Za-z][A-Za-z0-9_.-]{2,}|\\d+(?:\\.\\d+)+|\\d{4,}").matcher(query);
            while (exact.find() && clues.size() < 3) {
                String token = exact.group();
                clues.add(token);
            }
        }
        // 2) 证据中的引用线索：《X》、[[X]]、sourceRef、见/参照 X 文档。
        //    预留 3 条配额，保证“沿引用再查”不会被精确项挤掉。
        Pattern refPattern = Pattern.compile("《([^》]{2,30})》|\\[\\[([^\\]]{2,30})\\]\\]|见[《]?([^，。；、\\s]{2,20})[》]?文档|参照([^，。；、\\s]{2,20})文档");
        int refCount = 0;
        for (SearchHitVO hit : baseline) {
            if (clues.size() >= 8 || refCount >= 3) break;
            String snippet = hit.getSnippet();
            if (snippet == null) continue;
            java.util.regex.Matcher m = refPattern.matcher(snippet);
            while (m.find() && clues.size() < 8 && refCount < 3) {
                for (int g = 1; g <= m.groupCount(); g++) {
                    String ref = m.group(g);
                    if (ref != null && !ref.isBlank()) {
                        clues.add(ref.strip());
                        refCount++;
                        break;
                    }
                }
            }
            if (hit.getSourceRef() != null && !hit.getSourceRef().isBlank() && clues.size() < 8) {
                clues.add(hit.getSourceRef().strip());
            }
        }
        // 3) 子问题作为邻块线索（expand_context）
        if (subQueries != null) {
            for (String sub : subQueries) {
                if (clues.size() >= 8) break;
                if (sub != null && !sub.isBlank()) clues.add(sub);
            }
        }
        return List.copyOf(clues);
    }

    /**
     * RRF（Reciprocal Rank Fusion）合并多轮候选：只依赖排名，不需要跨轮次可比的分数值。
     * 对同一 chunk 取各轮贡献之和，保留首次出现的 hit 对象以免丢失 kbId/metadata 等字段。
     */
    static List<SearchHitVO> rrfMerge(List<List<SearchHitVO>> rounds, int limit) {
        if (rounds == null || rounds.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, RrfEntry> merged = new LinkedHashMap<>();
        for (List<SearchHitVO> round : rounds) {
            if (round == null) {
                continue;
            }
            for (int rank = 0; rank < round.size(); rank++) {
                SearchHitVO hit = round.get(rank);
                if (hit == null) {
                    continue;
                }
                String key = hitKey(hit);
                double contribution = 1.0d / (60.0d + rank + 1);
                RrfEntry existing = merged.get(key);
                if (existing == null) {
                    merged.put(key, new RrfEntry(hit, contribution));
                } else {
                    existing.score += contribution;
                }
            }
        }
        List<RrfEntry> sorted = new ArrayList<>(merged.values());
        sorted.sort(Comparator.comparingDouble((RrfEntry e) -> e.score).reversed());
        int resultSize = Math.min(Math.max(0, limit), sorted.size());
        List<SearchHitVO> result = new ArrayList<>(resultSize);
        for (int i = 0; i < resultSize; i++) {
            RrfEntry entry = sorted.get(i);
            entry.hit.setScore(Math.round(entry.score * 10000.0d) / 10000.0d);
            result.add(entry.hit);
        }
        return result;
    }

    private static final class RrfEntry {
        private final SearchHitVO hit;
        private double score;

        private RrfEntry(SearchHitVO hit, double score) {
            this.hit = hit;
            this.score = score;
        }
    }

    private static final class NegationCandidate {
        private final SearchHitVO hit;
        private final boolean negativeMatched;
        private final boolean anchored;

        private NegationCandidate(SearchHitVO hit, boolean negativeMatched, boolean anchored) {
            this.hit = hit;
            this.negativeMatched = negativeMatched;
            this.anchored = anchored;
        }
    }

    private List<SearchHitVO> suppressNegationHits(List<SearchHitVO> hits,
                                                    QueryRouteResolver.Decision decision) {
        return applyNegationPenalties(hits, decision, negationNegativeFactor, negationAnchorFactor);
    }

    /**
     * 否定/排除类查询的零成本排干扰。
     *
     * <p>两级处理：① 命中「不要返回 X」提取出的排除短语 → 直接剔除；
     * ② 查询明确要「废弃/不作为/不支持」一侧，只要存在带对比锚点的证据，
     * 就剔除连一个锚点都没有的候选（否则它们会靠通用关键词分数挤进 top10）。
     * 若剔除后为空则回退为「保留全部 + 降权重排」，保证不出现空结果。</p>
     */
    static List<SearchHitVO> applyNegationPenalties(List<SearchHitVO> hits,
                                                     QueryRouteResolver.Decision decision,
                                                     double negativeFactor, double anchorFactor) {
        if (hits == null || hits.isEmpty() || decision == null) {
            return hits;
        }
        List<NegationCandidate> candidates = new ArrayList<>();
        for (SearchHitVO hit : hits) {
            if (hit == null) {
                continue;
            }
            String text = hitText(hit);
            boolean negativeMatched = false;
            for (String term : decision.negativeTerms()) {
                if (term != null && !term.isBlank() && text.contains(term)) {
                    negativeMatched = true;
                    break;
                }
            }
            boolean anchored = true;
            if (!decision.contrastAnchors().isEmpty()) {
                anchored = false;
                for (String anchor : decision.contrastAnchors()) {
                    if (text.contains(anchor)) {
                        anchored = true;
                        break;
                    }
                }
            }
            double factor = negativeMatched ? negativeFactor
                    : (!anchored ? anchorFactor : 1.0d);
            if (Double.compare(factor, 1.0d) != 0) {
                if (hit.getScore() != null) {
                    hit.setScore(hit.getScore() * factor);
                }
                if (hit.getRerankScore() != null) {
                    hit.setRerankScore(hit.getRerankScore() * factor);
                }
            }
            candidates.add(new NegationCandidate(hit, negativeMatched, anchored));
        }

        boolean anyAnchored = candidates.stream().anyMatch(c -> c.anchored);
        List<SearchHitVO> kept = new ArrayList<>();
        int droppedNegative = 0;
        int droppedUnanchored = 0;
        for (NegationCandidate candidate : candidates) {
            if (candidate.negativeMatched) {
                droppedNegative++;
                continue;
            }
            if (anyAnchored && !decision.contrastAnchors().isEmpty() && !candidate.anchored) {
                droppedUnanchored++;
                continue;
            }
            kept.add(candidate.hit);
        }
        if (kept.isEmpty()) {
            LOGGER.warn("【分档路由】L1 排干扰剔除所有候选，回退为降权结果 | queryTerms={}",
                    decision.negativeTerms());
            for (NegationCandidate candidate : candidates) {
                kept.add(candidate.hit);
            }
            droppedNegative = 0;
            droppedUnanchored = 0;
        }
        kept.sort(Comparator.comparingDouble(
                (SearchHitVO h) -> h.getScore() != null ? h.getScore() : 0.0d).reversed());
        LOGGER.info("【分档路由】L1 排干扰完成 | input={} | kept={} | dropNegative={} | dropUnanchored={} | negTerms={} | anchors={}",
                candidates.size(), kept.size(), droppedNegative, droppedUnanchored,
                decision.negativeTerms(), decision.contrastAnchors());
        return kept;
    }

    private static String hitText(SearchHitVO hit) {
        StringBuilder sb = new StringBuilder();
        appendIfPresent(sb, hit.getTitle());
        appendIfPresent(sb, hit.getItemTitle());
        appendIfPresent(sb, hit.getSectionTitle());
        appendIfPresent(sb, hit.getSnippet());
        return sb.toString();
    }

    private static void appendIfPresent(StringBuilder sb, String value) {
        if (value != null && !value.isBlank()) {
            sb.append(value).append('\n');
        }
    }

    /** Level 0 元数据 prepend：只拼既有字段，不调用 LLM、不改写 snippet 正文。 */
    private void applyContextLabels(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return;
        }
        for (SearchHitVO hit : hits) {
            if (hit == null || hit.getContextLabel() != null) {
                continue;
            }
            List<String> parts = new ArrayList<>();
            if (hit.getItemTitle() != null && !hit.getItemTitle().isBlank()) {
                parts.add(hit.getItemTitle().strip());
            } else if (hit.getTitle() != null && !hit.getTitle().isBlank()) {
                parts.add(hit.getTitle().strip());
            }
            if (hit.getSectionTitle() != null && !hit.getSectionTitle().isBlank()) {
                String section = hit.getSectionTitle().strip();
                if (!parts.contains(section)) {
                    parts.add(section);
                }
            }
            if (hit.getSourcePage() != null) {
                parts.add("P" + hit.getSourcePage());
            }
            if (!parts.isEmpty()) {
                hit.setContextLabel(String.join(" / ", parts));
            }
        }
    }

    /**
     * 判断召回是否不足：结果为空，或最高融合分低于阈值。
     */
    private boolean isRecallInsufficient(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return true;
        }
        double maxScore = hits.stream()
                .map(SearchHitVO::getScore)
                .filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue)
                .max()
                .orElse(0.0);
        return maxScore < correctiveScoreThreshold;
    }

    /**
     * Corrective RAG 简化版：改写 query 后重检一次（严格 bounded，最多一次）。
     *
     * <p>改写结果与原 query 相同或改写失败时，保留原召回结果，避免无意义开销。</p>
     */
    private List<SearchHitVO> correctiveRecheck(SearchRequest request, List<SearchHitVO> originalHits,
                                                 String effectiveQuery, List<Long> kbIds,
                                                 String searchMode, int topK, SearchIntentPreset intentPreset,
                                                 double wVector, double wBm25, double wTitle, double wEntity,
                                                 double wTag, double mhBonus) {
        String recheckedQuery = effectiveQuery;
        try {
            PythonServiceGateway.RewriteResult result = pythonServiceGateway.rewriteQuery(effectiveQuery);
            if (result != null && result.getRewrittenQuery() != null
                    && !result.getRewrittenQuery().isBlank()) {
                recheckedQuery = result.getRewrittenQuery();
            }
        } catch (RuntimeException e) {
            LOGGER.warn("【CRAG】改写失败，保留原召回结果 | query={}", effectiveQuery, e);
            return originalHits;
        }
        if (recheckedQuery.equals(effectiveQuery)) {
            LOGGER.info("【CRAG】改写无变化，保留原召回结果 | query={}", effectiveQuery);
            return originalHits;
        }
        LOGGER.info("【CRAG】检索不足触发改写重检 | before={} | after={} | hits={}",
                effectiveQuery, recheckedQuery, originalHits.size());
        // 延续 HyDE 语义：二次检索同样用假设文档做 embedding，避免召回质量倒退
        String recheckedEmbeddingQuery = recheckedQuery;
        if (isHydeEnabled(request)) {
            Map<String, Object> llmConfig = resolveLlmModelConfig(kbIds);
            String hydeDoc = pythonServiceGateway.hyde(recheckedQuery, llmConfig);
            if (hydeDoc != null && !hydeDoc.isBlank()) {
                recheckedEmbeddingQuery = hydeDoc;
            }
        }
        List<SearchHitVO> recheckedHits = multiRecallInJava(recheckedQuery, recheckedEmbeddingQuery, kbIds,
                request.getItemIds(), searchMode, topK, request.getFilters(), request.getExclude(), intentPreset,
                wVector, wBm25, wTitle, wEntity, wTag, mhBonus, request.getFusionStrategy());
        if (recheckedHits.isEmpty()) {
            return originalHits;
        }
        // 二次召回结果与已有候选（含关系/子图增强）合并去重，不能因“二次结果非空”整体替换。
        return mergeCandidateLists(originalHits, recheckedHits);
    }

    /**
     * 合并两批候选：保留 primary 中的既有证据（关系/子图候选），按稳定键去重后按分数降序重排。
     */
    static List<SearchHitVO> mergeCandidateLists(List<SearchHitVO> primary, List<SearchHitVO> secondary) {
        if (primary == null || primary.isEmpty()) {
            return secondary == null ? Collections.emptyList() : new ArrayList<>(secondary);
        }
        Map<String, SearchHitVO> merged = new LinkedHashMap<>();
        for (SearchHitVO hit : primary) {
            merged.put(hitKey(hit), hit);
        }
        if (secondary != null) {
            for (SearchHitVO hit : secondary) {
                merged.putIfAbsent(hitKey(hit), hit);
            }
        }
        List<SearchHitVO> result = new ArrayList<>(merged.values());
        result.sort((a, b) -> {
            double sa = a.getScore() != null ? a.getScore() : 0d;
            double sb = b.getScore() != null ? b.getScore() : 0d;
            return Double.compare(sb, sa);
        });
        return result;
    }

    /**
     * 多跳问题补充召回：从 query 提取实体名，取各知识库的局部子图关联分块，
     * 去重后并入已有候选（子图分块作为额外证据，不覆盖原结果）。
     */
    private List<SearchHitVO> appendSubgraphCandidates(List<SearchHitVO> hits, String query,
                                                        List<Long> kbIds, int topK) {
        List<String> entityNames = extractEntityNames(query);
        if (entityNames.isEmpty()) {
            LOGGER.debug("【多跳路由】未提取到实体候选，跳过子图补充 | query={}", query);
            return hits;
        }
        Set<String> existingKeys = hits == null ? Collections.emptySet()
                : hits.stream().map(SearchDomainService::hitKey).collect(Collectors.toSet());
        List<SearchHitVO> merged = hits == null ? new ArrayList<>() : new ArrayList<>(hits);
        int added = 0;
        // 严格受请求 limit 约束：多跳补充的总量不突破 topK，避免返回条数超出契约
        int budget = Math.max(0, topK - merged.size());
        for (Long kbId : kbIds) {
            if (budget <= 0) {
                break;
            }
            try {
                List<SearchHitVO> subHits = pythonServiceGateway.graphSubgraphChunks(
                        String.valueOf(kbId), entityNames, 2, budget);
                for (SearchHitVO h : subHits) {
                    String key = hitKey(h);
                    if (existingKeys.add(key)) {
                        merged.add(h);
                        added++;
                        budget--;
                        if (budget <= 0) {
                            break;
                        }
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.warn("【多跳路由】子图补充失败，跳过 kbId={}", kbId, e);
            }
        }
        LOGGER.info("【多跳路由】子图补充完成 | query={} | entities={} | added={}",
                query, entityNames, added);
        return merged;
    }

    private static String hitKey(SearchHitVO h) {
        if (h.getChunkId() != null && !h.getChunkId().isEmpty()) {
            return h.getChunkId();
        }
        return (h.getItemId() == null ? "" : h.getItemId()) + "::" + (h.getTitle() == null ? "" : h.getTitle());
    }

    /**
     * 图谱上下文结果：Graph-to-Text 正文 + 可回链原文的关系依据。
     *
     * <p>供问答层一次取全，避免为展示「关系依据」重复请求 Python/Neo4j。</p>
     */
    public record GraphContext(String text,
                               List<Map<String, Object>> relations,
                               List<SearchHitVO> chunks) {
        public static GraphContext empty() {
            return new GraphContext("", List.of(), List.of());
        }
    }

    /**
     * Graph-to-Text：提取 query 实体后取局部子图，返回序列化后的自然语言描述。
     *
     * <p>供问答层（AskUseCase）在启用图上下文时注入 LLM prompt。无实体或空图返回空串。</p>
     */
    public String buildGraphContextText(String query, List<Long> kbIds) {
        return buildGraphContext(query, kbIds).text();
    }

    /**
     * 构建图谱上下文（关系依据）：向量先行命中实体后，取 1~2 跳局部子图，
     * 同时产出 Graph-to-Text 正文、关系三元组与可回链原文的关联分块。
     *
     * <p>任一步失败均降级为空上下文，不阻断主问答链路；图谱关闭时不发起 Neo4j 请求。</p>
     */
    public GraphContext buildGraphContext(String query, List<Long> kbIds) {
        if (query == null || query.isBlank() || kbIds == null || kbIds.isEmpty()) {
            return GraphContext.empty();
        }
        // 图谱关闭时直接返回空上下文，不请求 Python/Neo4j。
        if (!isGraphEnabledForKbs(kbIds)) {
            return GraphContext.empty();
        }
        List<String> entityNames = extractEntityNames(query);
        if (entityNames.isEmpty()) {
            return GraphContext.empty();
        }
        StringBuilder text = new StringBuilder();
        List<Map<String, Object>> relations = new ArrayList<>();
        List<SearchHitVO> chunks = new ArrayList<>();
        for (Long kbId : kbIds) {
            try {
                Map<String, Object> subgraph = pythonServiceGateway.graphSubgraph(
                        String.valueOf(kbId), entityNames, 2, 50);
                Object graphText = subgraph.get("graph_text");
                if (graphText != null && !String.valueOf(graphText).isBlank()) {
                    text.append(String.valueOf(graphText)).append(' ');
                }
                Object rawEdges = subgraph.get("edges");
                if (rawEdges instanceof List<?> edges) {
                    for (Object edge : edges) {
                        if (!(edge instanceof Map<?, ?> e)) {
                            continue;
                        }
                        Map<String, Object> relation = new LinkedHashMap<>();
                        relation.put("source", e.get("from_name"));
                        relation.put("sourceType", e.get("from_type"));
                        relation.put("relation", e.get("relation"));
                        relation.put("target", e.get("to_name"));
                        relation.put("targetType", e.get("to_type"));
                        if (relation.get("source") != null && relation.get("target") != null) {
                            relations.add(relation);
                        }
                    }
                }
                Object rawChunks = subgraph.get("chunks");
                if (rawChunks instanceof List<?> list) {
                    for (Object c : list) {
                        if (!(c instanceof Map<?, ?> item)) {
                            continue;
                        }
                        SearchHitVO hit = new SearchHitVO();
                        hit.setKbId(String.valueOf(kbId));
                        hit.setItemId(item.get("item_id") == null ? null : String.valueOf(item.get("item_id")));
                        hit.setChunkId(item.get("chunk_id") == null ? null : String.valueOf(item.get("chunk_id")));
                        String snippet = item.get("chunk_text") == null ? null : String.valueOf(item.get("chunk_text"));
                        hit.setSnippet(snippet);
                        hit.setSnippetLength(snippet == null ? 0 : snippet.length());
                        try {
                            Object score = item.get("match_score");
                            if (score instanceof Number n) {
                                hit.setScore(n.doubleValue());
                            }
                        } catch (Exception ignored) {
                            // 忽略异常分值，保留默认 0
                        }
                        chunks.add(hit);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("【Graph-to-Text】子图上下文获取降级 | kbId={}", kbId, e);
            }
        }
        backfillItemTitles(chunks);
        String result = text.toString().trim();
        LOGGER.info("【Graph-to-Text】图上下文生成 | query={} | entities={} | len={} | relations={} | chunks={}",
                query, entityNames, result.length(), relations.size(), chunks.size());
        return new GraphContext(result, relations, chunks);
    }

    // ---- query rewrite ----

    private String resolveEffectiveQuery(SearchRequest request) {
        try {
            PythonServiceGateway.RewriteResult result = pythonServiceGateway.rewriteQuery(request.getQuery());
            // 缓存 enhancedQuery，供后续 resolveEmbeddingQuery 使用
            this.cachedRewriteResult = result;
            return result.getRewrittenQuery();
        } catch (RuntimeException exception) {
            LOGGER.warn("Rewrite query failed, fallback to original query");
            this.cachedRewriteResult = null;
            return request.getQuery();
        }
    }

    /**
     * 解析用于 embedding / 向量检索的查询词。
     * 优先使用 Python 返回的 enhanced_query（同义词扩展版），
     * 增强向量召回的语义覆盖面；回退到 rewrittenQuery。
     */
    private String resolveEmbeddingQuery(SearchRequest request, String effectiveQuery) {
        if (cachedRewriteResult != null && cachedRewriteResult.getEnhancedQuery() != null) {
            LOGGER.info("【向量检索】使用 enhanced_query 做 embedding | 长度={}", cachedRewriteResult.getEnhancedQuery().length());
            return cachedRewriteResult.getEnhancedQuery();
        }
        return effectiveQuery;
    }

    /** 单次 search 调用内缓存的 rewrite 结果，线程不安全（search 方法在单线程中执行） */
    private PythonServiceGateway.RewriteResult cachedRewriteResult;

    /**
     * 从知识库配置中解析 embedding 模型。
     *
     * <p>设计依据：{@code RAG知识库表结构详细设计.md} §8.5.5 ext_attrs.embeddingModel</p>
     * <p>取第一个 kb 的 embedding 模型配置，未配置时返回 null 由 VectorStore 实现回退全局配置。</p>
     */
    /**
     * 判断给定的知识库集合中是否有任一库启用了图谱（KB 级 enableGraph 开关）。
     *
     * <p>关闭图谱的 KB 不应产生任何图谱读写与 LLM 开销。这里读取各 KB 的
     * configSnapshot（ext_attrs）中的 enableGraph，缺省视为 false，任一为 true 即启用。
     * 部署级总闸 NEO4J_ENABLED 由 Python 侧客户端与网关兜底（AND 关系）。</p>
     */
    private boolean isGraphEnabledForKbs(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return false;
        }
        for (Long kbId : kbIds) {
            try {
                String config = knowledgeBaseRepository.getConfigSnapshot(kbId);
                if (config == null || config.isBlank() || "{}".equals(config)) {
                    continue;
                }
                boolean enabled = cn.hutool.json.JSONUtil.parseObj(config).getBool("enableGraph", Boolean.FALSE);
                if (enabled) {
                    return true;
                }
            } catch (Exception e) {
                LOGGER.debug("【图谱开关】解析 KB 图谱开关失败，按关闭处理 | kbId={}", kbId, e);
            }
        }
        return false;
    }

    /** 供 AskUseCase 等外部链路查询图谱上下文前判断开关。 */
    public boolean isGraphEnabled(List<Long> kbIds) {
        return isGraphEnabledForKbs(kbIds);
    }

    private String resolveEmbeddingModel(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return null;
        }
        return knowledgeBaseRepository.getEmbeddingModel(kbIds.get(0));
    }

    /**
     * 从知识库配置中解析 reranker 模型名称。
     *
     * <p>取第一个 kb 的 reranker 模型配置，未配置时返回 null。</p>
     */
    private String resolveRerankerModel(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return null;
        }
        return knowledgeBaseRepository.getRerankerModel(kbIds.get(0));
    }

    // ---- Java 多路召回 ----

    /**
     * Java 直查 Qdrant + OpenSearch 完成多路召回并融合。
     * v1.3 新增：支持 filters（must）和 exclude（must_not）过滤参数。
     */
    private List<SearchHitVO> multiRecallInJava(String query, String embeddingQuery, List<Long> kbIds,
                                                 List<String> itemIds, String searchMode, int topK,
                                                 Map<String, Object> filters,
                                                 Map<String, Object> exclude,
                                                 SearchIntentPreset intentPreset,
                                                 double wVector, double wBm25, double wTitle, double wEntity,
                                                 double wTag, double mhBonus, String fusionStrategy) {
        // v1.3：合并 filters（must）和 exclude（must_not）为 OpenSearch DSL
        // 注：Qdrant 的过滤翻译已下沉至 VectorStore 实现（QdrantGateway），此处仅处理 OpenSearch 一路
        Map<String, Object> opensearchFilter = buildOpenSearchFilter(filters, exclude);
        if (filters != null && !filters.isEmpty()) {
            LOGGER.debug("【Java多路召回】正向过滤已转换 | filters_count={}", filters.size());
        }
        if (exclude != null && !exclude.isEmpty()) {
            LOGGER.debug("【Java多路召回】排除过滤已转换 | exclude_count={}", exclude.size());
        }

        // v1.7：意图预设的 topK 参数
        int vTopK = intentPreset != null ? intentPreset.vectorTopK : topK;
        int bTopK = intentPreset != null ? intentPreset.bm25TopK : topK;
        int tTopK = intentPreset != null ? intentPreset.titleTopK : topK;
        int eTopK = intentPreset != null ? intentPreset.entityTopK : topK;
        int tagTopK = intentPreset != null ? intentPreset.tagTopK : topK;

        List<SearchHitVO> vectorHits = Collections.emptyList();
        List<SearchHitVO> bm25Hits = Collections.emptyList();
        List<SearchHitVO> titleHits = Collections.emptyList();
        List<SearchHitVO> entityHits = Collections.emptyList();
        List<SearchHitVO> tagHits = Collections.emptyList();

        // 五路互不依赖：打包为独立任务并行执行，总耗时由最慢一路决定而非求和。
        // 每路异常/超时均降级为空结果，不阻断其余路与融合；关闭并行开关时退回顺序执行。
        List<RecallTask> tasks = new ArrayList<>(5);

        // 向量召回 (vector / hybrid) — 使用 enhanced_query 做 embedding 以提升召回覆盖面
        if ("vector".equalsIgnoreCase(searchMode) || "hybrid".equalsIgnoreCase(searchMode)) {
            tasks.add(new RecallTask("vector", "向量", () -> {
                // 从知识库配置读取 embedding 模型（设计依据：ext_attrs.embeddingModel）
                String kbEmbeddingModel = resolveEmbeddingModel(kbIds);
                List<SearchHitVO> hits = vectorStore.vectorSearch(
                    embeddingQuery, kbIds, itemIds, vTopK, filters, exclude, kbEmbeddingModel);
                LOGGER.info("【Java多路召回】向量召回完成 | embeddingQuery={} | 命中={}", embeddingQuery, hits.size());
                return hits;
            }));
        }

        // BM25 召回 (keyword / hybrid)
        if ("keyword".equalsIgnoreCase(searchMode) || "hybrid".equalsIgnoreCase(searchMode)) {
            tasks.add(new RecallTask("bm25", "BM25", () -> {
                // 词法检索走 LexicalStore 端口；此处为 keyword 单一快速路径的重载调用
                List<SearchHitVO> hits = lexicalStore.searchByQuery(query, kbIds, itemIds, bTopK, opensearchFilter);
                LOGGER.info("【Java多路召回】BM25召回完成 | 命中={}", hits.size());
                return hits;
            }));
        }

        // 标题召回 (title_tag / hybrid)
        if ("title_tag".equalsIgnoreCase(searchMode) || "hybrid".equalsIgnoreCase(searchMode)) {
            tasks.add(new RecallTask("title", "标题", () -> {
                List<SearchHitVO> hits = lexicalStore.searchByTitle(query, kbIds, itemIds, tTopK, opensearchFilter);
                LOGGER.info("【Java多路召回】标题召回完成 | 命中={}", hits.size());
                return hits;
            }));
        }

        // 实体锚定召回 (仅 hybrid 模式) — 通过 Neo4j 检索与 query 中实体关联的分块
        // 图谱关闭时短路：不调用 /graph/entity_search，避免无谓的实体抽取 LLM 与请求开销。
        // 存在 filters/exclude 时同样短路：Neo4j 实体检索接口不支持元数据过滤，
        // 与多跳子图一致禁用该路，避免把本应被过滤的内容混入结果，同时省掉最慢一路的开销。
        boolean hasFiltersOrExclude = (filters != null && !filters.isEmpty())
                || (exclude != null && !exclude.isEmpty());
        if ("hybrid".equalsIgnoreCase(searchMode) && !hasFiltersOrExclude && isGraphEnabledForKbs(kbIds)) {
            tasks.add(new RecallTask("entity", "实体锚定", () -> {
                List<String> kbStrIds = kbIds.stream().map(String::valueOf).collect(Collectors.toList());
                List<String> entityNames = extractEntityNames(query);
                if (entityNames.isEmpty()) {
                    LOGGER.debug("【Java多路召回】实体锚定跳过（query 中未提取到实体候选词）| query={}", query);
                    return Collections.<SearchHitVO>emptyList();
                }
                List<SearchHitVO> hits = filterByItemIds(
                    pythonServiceGateway.graphEntitySearch(kbStrIds, entityNames, eTopK), itemIds);
                LOGGER.info("【Java多路召回】实体锚定召回完成 | entities={} | 命中={}", entityNames, hits.size());
                if (hits.isEmpty()) {
                    LOGGER.warn(
                        "【Java多路召回】实体锚定召回 hits=0 | query={} | kbIds={} | entityCandidates={}",
                        query, kbStrIds, entityNames
                    );
                }
                return hits;
            }));
        }

        // 标签召回 (title_tag / hybrid) — §3.9.6 独立标签召回管道
        if ("title_tag".equalsIgnoreCase(searchMode) || "hybrid".equalsIgnoreCase(searchMode)) {
            tasks.add(new RecallTask("tag", "标签", () -> {
                List<SearchHitVO> hits = lexicalStore.searchByTags(query, kbIds, itemIds, tagTopK, opensearchFilter);
                LOGGER.info("【Java多路召回】标签召回完成 | 命中={}", hits.size());
                return hits;
            }));
        }

        Map<String, List<SearchHitVO>> hitsByName = runRecallTasks(tasks);
        vectorHits = hitsByName.getOrDefault("vector", Collections.emptyList());
        bm25Hits = hitsByName.getOrDefault("bm25", Collections.emptyList());
        titleHits = hitsByName.getOrDefault("title", Collections.emptyList());
        entityHits = hitsByName.getOrDefault("entity", Collections.emptyList());
        tagHits = hitsByName.getOrDefault("tag", Collections.emptyList());

        // 融合：默认归一化加权；显式 rrf 时按排名融合（免疫跨路分数尺度差异）
        if ("rrf".equalsIgnoreCase(fusionStrategy)) {
            return mergeByRrf(vectorHits, bm25Hits, titleHits, entityHits, tagHits, topK);
        }
        return mergeAndRank(vectorHits, bm25Hits, titleHits, entityHits, tagHits, topK, wVector, wBm25, wTitle, wEntity, wTag, mhBonus);
    }

    /** 单路召回任务：key 用于结果归位，label 用于日志。 */
    record RecallTask(String key, String label, Supplier<List<SearchHitVO>> supplier) {}

    /**
     * 执行多路召回任务。并行时所有路同时提交，按固定顺序等待归位；
     * 单路异常/超时降级为空结果，保证融合输入恒定且任一路故障不拖垮整次检索。
     */
    Map<String, List<SearchHitVO>> runRecallTasks(List<RecallTask> tasks) {
        return runRecallTasks(tasks, recallTimeoutMs);
    }

    /** 与 {@link #runRecallTasks(List)} 相同，但允许调用方指定独立单路超时（如 L2 子问题）。 */
    Map<String, List<SearchHitVO>> runRecallTasks(List<RecallTask> tasks, long timeoutMs) {
        Map<String, List<SearchHitVO>> hitsByName = new LinkedHashMap<>();
        if (tasks.isEmpty()) {
            return hitsByName;
        }
        if (!parallelRecallEnabled) {
            for (RecallTask task : tasks) {
                hitsByName.put(task.key(), invokeRecallTask(task));
            }
            return hitsByName;
        }
        ThreadPoolExecutor executor = recallExecutor();
        Thread caller = Thread.currentThread();
        String traceId = TraceIdHolder.getOrCreate();
        List<Map.Entry<RecallTask, Future<List<SearchHitVO>>>> pending = new ArrayList<>(tasks.size());
        for (RecallTask task : tasks) {
            Future<List<SearchHitVO>> future = executor.submit(() -> {
                // CallerRunsPolicy 可能在调用线程直接执行，不能清掉调用方的 ThreadLocal
                boolean workerThread = Thread.currentThread() != caller;
                if (workerThread) {
                    TraceIdHolder.set(traceId);
                }
                try {
                    return invokeRecallTask(task);
                } finally {
                    if (workerThread) {
                        TraceIdHolder.clear();
                        // Future.cancel(true) 留下的中断标志不能带给池中的下一个任务
                        Thread.interrupted();
                    }
                }
            });
            pending.add(Map.entry(task, future));
        }
        for (Map.Entry<RecallTask, Future<List<SearchHitVO>>> entry : pending) {
            hitsByName.put(entry.getKey().key(), awaitRecallResult(entry.getKey(), entry.getValue(), timeoutMs));
        }
        return hitsByName;
    }

    List<SearchHitVO> invokeRecallTask(RecallTask task) {
        try {
            List<SearchHitVO> hits = task.supplier().get();
            return hits == null ? Collections.emptyList() : hits;
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) {
                LOGGER.debug("【Java多路召回】{}召回已取消（超时/中断）| traceId={}",
                    task.label(), TraceIdHolder.getOrCreate());
            } else {
                LOGGER.warn("【Java多路召回】{}召回失败，跳过 | traceId={}",
                    task.label(), TraceIdHolder.getOrCreate(), e);
            }
            return Collections.emptyList();
        }
    }

    List<SearchHitVO> awaitRecallResult(RecallTask task, Future<List<SearchHitVO>> future) {
        return awaitRecallResult(task, future, recallTimeoutMs);
    }

    List<SearchHitVO> awaitRecallResult(RecallTask task, Future<List<SearchHitVO>> future, long timeoutMs) {
        try {
            List<SearchHitVO> hits = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return hits == null ? Collections.emptyList() : hits;
        } catch (TimeoutException e) {
            future.cancel(true);
            LOGGER.warn("【Java多路召回】{}召回超时，降级跳过 | timeout={}ms | traceId={}",
                task.label(), timeoutMs, TraceIdHolder.getOrCreate());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            LOGGER.warn("【Java多路召回】{}召回被中断，降级跳过 | traceId={}",
                task.label(), TraceIdHolder.getOrCreate());
        } catch (ExecutionException e) {
            LOGGER.warn("【Java多路召回】{}召回异常，降级跳过 | traceId={}",
                task.label(), TraceIdHolder.getOrCreate(), e.getCause());
        }
        return Collections.emptyList();
    }

    /**
     * 多路 RRF 融合：把各召回通道视为独立轮次，复用 rrfMerge。
     * 只依赖排名，不归一化分数；结果仍经过与加权融合相同的 topK 截断。
     */
    private List<SearchHitVO> mergeByRrf(List<SearchHitVO> vectorHits, List<SearchHitVO> bm25Hits,
                                         List<SearchHitVO> titleHits, List<SearchHitVO> entityHits,
                                         List<SearchHitVO> tagHits, int topK) {
        List<List<SearchHitVO>> rounds = new ArrayList<>(5);
        rounds.add(vectorHits);
        rounds.add(bm25Hits);
        rounds.add(titleHits);
        rounds.add(entityHits);
        rounds.add(tagHits);
        return rrfMerge(rounds, topK);
    }

    // ---- 融合逻辑（与 Python multi_recall_worker 保持一致） ----

    private List<SearchHitVO> filterByItemIds(List<SearchHitVO> hits, List<String> itemIds) {
        if (hits == null || hits.isEmpty() || itemIds == null || itemIds.isEmpty()) {
            return hits == null ? Collections.emptyList() : hits;
        }
        Set<String> allowedItemIds = new HashSet<>(itemIds);
        return hits.stream()
                .filter(hit -> hit.getItemId() != null && allowedItemIds.contains(hit.getItemId()))
                .collect(Collectors.toList());
    }

    // ---- 融合逻辑（与 Python multi_recall_worker 保持一致） ----

    /**
     * 多路召回归一化、加权融合、去重、排序。
     */
    private List<SearchHitVO> mergeAndRank(List<SearchHitVO> vectorHits,
                                            List<SearchHitVO> bm25Hits,
                                            List<SearchHitVO> titleHits,
                                            List<SearchHitVO> entityHits,
                                            List<SearchHitVO> tagHits,
                                            int topK,
                                            double wVector, double wBm25, double wTitle, double wEntity,
                                            double wTag, double mhBonus) {
        normalizeScores(vectorHits);
        normalizeScores(bm25Hits);
        normalizeScores(titleHits);
        normalizeScores(entityHits);
        normalizeScores(tagHits);

        // key = itemId + "::" + title, 用作去重键
        Map<String, MergedHit> merged = new LinkedHashMap<>();

        accumulateHits(merged, vectorHits, wVector, "vector");
        accumulateHits(merged, bm25Hits, wBm25, "bm25");
        accumulateHits(merged, titleHits, wTitle, "title_tag");
        accumulateHits(merged, entityHits, wEntity, "entity");
        accumulateHits(merged, tagHits, wTag, "tag");

        // 转换为列表并按 fusedScore 降序
        List<MergedHit> sorted = new ArrayList<>(merged.values());
        sorted.sort(Comparator.comparingDouble(MergedHit::getFusedScore).reversed());

        // v1.8 内容多样性过滤：限制每篇文档最多 3 条，避免单文档淹没 topK
        List<MergedHit> diverse = applyDiversityFilter(sorted, 3);

        List<SearchHitVO> result = new ArrayList<>(Math.min(topK, diverse.size()));
        for (int i = 0; i < Math.min(topK, diverse.size()); i++) {
            result.add(diverse.get(i).toHitVO());
        }
        return result;
    }

    /**
     * 内容多样性过滤：限制同一 itemId 的最大命中数。
     *
     * <p>场景：长文档（如流程图、表格）的多个 chunk 共享同一 itemId，
     * dedup key（itemId+title）无法区分时，同一文档的相似 chunk 会占满 topK，
     * 导致检索结果缺乏多样性。此过滤确保每篇文档最多 maxPerItem 条命中。</p>
     *
     * @param sorted     按 fusedScore 降序排列的融合结果
     * @param maxPerItem 每篇文档最多保留条数
     * @return 过滤后的结果列表
     */
    private List<MergedHit> applyDiversityFilter(List<MergedHit> sorted, int maxPerItem) {
        if (sorted == null || sorted.isEmpty() || maxPerItem <= 0) {
            return sorted;
        }
        Map<String, Integer> itemIdCount = new HashMap<>();
        List<MergedHit> filtered = new ArrayList<>(sorted.size());
        int skipped = 0;
        for (MergedHit hit : sorted) {
            String itemId = hit.getItemId();
            if (itemId != null && !itemId.isEmpty()) {
                int count = itemIdCount.getOrDefault(itemId, 0);
                if (count >= maxPerItem) {
                    skipped++;
                    continue;
                }
                itemIdCount.put(itemId, count + 1);
            }
            filtered.add(hit);
        }
        if (skipped > 0) {
            LOGGER.info("【多样性过滤】跳过 {} 条同文档冗余命中 | 保留 {} 条 | maxPerItem={}",
                skipped, filtered.size(), maxPerItem);
        }
        return filtered;
    }

    /**
     * 将单路召回结果累积到合并映射中。
     */
    private void accumulateHits(Map<String, MergedHit> merged, List<SearchHitVO> hits,
                                 double weight, String sourceLabel) {
        for (SearchHitVO hit : hits) {
            String key = buildDedupKey(hit);
            MergedHit mh = merged.get(key);
            if (mh == null) {
                mh = new MergedHit(hit);
                merged.put(key, mh);
            } else {
                mh.recordHitCount();
            }
            double weightedScore = hit.getScore() != null ? hit.getScore() * weight : 0d;
            mh.addSourceScore(sourceLabel, weightedScore);
        }
    }

    /**
     * 分数归一化到 [0, 1]：除以该路中的最大值，避免量纲差异。
     */
    private void normalizeScores(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) return;
        double maxScore = 0d;
        for (SearchHitVO h : hits) {
            if (h.getScore() != null && h.getScore() > maxScore) {
                maxScore = h.getScore();
            }
        }
        if (maxScore > 0d) {
            for (SearchHitVO h : hits) {
                if (h.getScore() != null) {
                    h.setScore(h.getScore() / maxScore);
                }
            }
        }
    }

    private String buildDedupKey(SearchHitVO hit) {
        // 优先用 chunkId 唯一标识一个分块：同一文档同章节的多个 chunk 拥有不同 chunkId，
        // 若用 itemId+title 作键会被误合并，直接吞掉召回结果。
        if (hit.getChunkId() != null && !hit.getChunkId().isBlank()) {
            return "chunk::" + hit.getChunkId();
        }
        // 兜底：无 chunkId 时（如图谱子图候选）用 itemId + title + chunkNo 尽量区分
        String itemId = hit.getItemId() != null ? hit.getItemId() : "";
        String title = hit.getTitle() != null ? hit.getTitle().trim() : "";
        String chunkNo = hit.getChunkNo() != null ? String.valueOf(hit.getChunkNo()) : "";
        return "fallback::" + itemId + "::" + title + "::" + chunkNo;
    }

    // ---- relationship-enhanced retrieval ----

    /**
     * 将声明图候选附加到基线召回结果。只有显式启用且已完成授权 KB 过滤时才调用 Python；
     * 图侧失败或无候选时严格保留基线结果。
     */
    private List<SearchHitVO> appendRelationshipCandidates(SearchRequest request,
                                                             List<SearchHitVO> baselineHits,
                                                             List<Long> kbIds) {
        SearchRequest.RelationshipExpansion expansion = request.getRelationshipExpansion();
        if (expansion == null || !Boolean.TRUE.equals(expansion.getEnabled())
                || kbIds == null || kbIds.isEmpty()
                || expansion.getAnchorEntityIds() == null || expansion.getAnchorEntityIds().isEmpty()
                || expansion.getSourceNamespace() == null || expansion.getSourceNamespace().isBlank()) {
            return baselineHits;
        }

        List<String> allowedKbIds = kbIds.stream().map(String::valueOf).collect(Collectors.toList());
        List<SearchHitVO> relationshipHits = pythonServiceGateway.relationshipExpand(
                allowedKbIds,
                expansion.getSourceNamespace(),
                expansion.getAnchorEntityIds(),
                expansion.getMaxHops() != null ? expansion.getMaxHops() : 1,
                expansion.getNeighborLimit() != null ? expansion.getNeighborLimit() : 50,
                expansion.getChunkLimit() != null ? expansion.getChunkLimit() : 50,
                expansion.getAllowedRelations());
        if (relationshipHits.isEmpty()) {
            return baselineHits;
        }

        Map<String, SearchHitVO> deduplicated = new LinkedHashMap<>();
        Map<String, SearchHitVO> baselineByItemId = new LinkedHashMap<>();
        if (baselineHits != null) {
            for (SearchHitVO hit : baselineHits) {
                deduplicated.put(buildDedupKey(hit), hit);
                if (hit.getItemId() != null && !hit.getItemId().isBlank()) {
                    baselineByItemId.putIfAbsent(hit.getItemId(), hit);
                }
            }
        }
        for (SearchHitVO hit : relationshipHits) {
            String key = buildDedupKey(hit);
            SearchHitVO existing = deduplicated.get(key);
            if (existing == null && hit.getItemId() != null && !hit.getItemId().isBlank()) {
                existing = baselineByItemId.get(hit.getItemId());
            }
            if (existing == null) {
                deduplicated.put(key, hit);
            } else if (existing.getMetadata() == null || !existing.getMetadata().containsKey("source")) {
                existing.setMetadata(hit.getMetadata());
            }
        }
        List<SearchHitVO> mergedHits = new ArrayList<>(deduplicated.values());
        LOGGER.info("【关系增强检索】基线={} | 关系候选={} | 合并后={} | kbCount={} | namespace={}",
                baselineHits != null ? baselineHits.size() : 0, relationshipHits.size(), mergedHits.size(),
                allowedKbIds.size(), expansion.getSourceNamespace());
        return mergedHits;
    }

    // ---- rerank ----

    private List<SearchHitVO> rerankHits(String query, List<SearchHitVO> hits, List<Long> kbIds) {
        if (hits == null || hits.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            // Resolve reranker model config: KB ext_attrs.rerankerModel → kb_model default
            Map<String, Object> modelConfig = resolveRerankerModelConfig(kbIds);
            List<SearchHitVO> reranked = pythonServiceGateway.rerank(query, hits, modelConfig);
            // 将 rerank 后的分数回填到原始对象，保护 kbId/metadata/highlights 等字段不丢失
            mergeRerankScores(hits, reranked);
            return hits;
        } catch (RuntimeException exception) {
            LOGGER.warn("Rerank hits failed, fallback to original hit order");
            return hits;
        }
    }

    /**
     * 将 Python rerank 返回的新分数回填到原始 SearchHitVO 列表中。
     * 以 item_id 为键做匹配，避免 mapCandidates 创建新对象导致 kbId/metadata/highlights 等字段丢失。
     */
    private void mergeRerankScores(List<SearchHitVO> originals, List<SearchHitVO> reranked) {
        // 以 chunkId 为主键回填 rerank 分数：同一 itemId 下有多个分块，
        // 若只按 itemId 匹配会把同一个分数覆盖到多篇块上，导致排序错乱。
        Map<String, Double> scoreByChunkId = new LinkedHashMap<>();
        Map<String, Double> scoreByItemId = new LinkedHashMap<>();
        for (SearchHitVO r : reranked) {
            if (r.getScore() == null) continue;
            if (r.getChunkId() != null && !r.getChunkId().isBlank()) {
                scoreByChunkId.put(r.getChunkId(), r.getScore());
            } else if (r.getItemId() != null) {
                scoreByItemId.putIfAbsent(r.getItemId(), r.getScore());
            }
        }
        for (SearchHitVO original : originals) {
            Double newScore = null;
            if (original.getChunkId() != null && !original.getChunkId().isBlank()) {
                newScore = scoreByChunkId.get(original.getChunkId());
            }
            if (newScore == null && original.getItemId() != null) {
                newScore = scoreByItemId.get(original.getItemId());
            }
            if (newScore != null) {
                original.setRerankScore(newScore);
                original.setScore(newScore);
            }
        }
        // 按 rerank 分数降序重排
        originals.sort((a, b) -> {
            double sa = a.getScore() != null ? a.getScore() : 0d;
            double sb = b.getScore() != null ? b.getScore() : 0d;
            return Double.compare(sb, sa);
        });
    }

    /**
     * 解析 reranker 模型配置，传给 Python rerank 接口。
     *
     * <p>优先级：KB ext_attrs.rerankerModel → kb_model 默认 reranker → null</p>
     */
    private Map<String, Object> resolveRerankerModelConfig(List<Long> kbIds) {
        String modelCode = resolveRerankerModel(kbIds);
        // 回退到 kb_model 默认
        if (modelCode == null) {
            try {
                ModelVO defaultReranker = modelDomainService.getDefaultByType("reranker");
                if (defaultReranker != null) {
                    modelCode = defaultReranker.getModelCode();
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to get default reranker model", e);
            }
        }
        if (modelCode == null) {
            return null;
        }
        final String resolvedCode = modelCode;
        try {
            ModelVO model = modelDomainService.listByType("reranker").stream()
                .filter(m -> resolvedCode.equals(m.getModelCode()))
                .findFirst().orElse(null);
            if (model == null) {
                return null;
            }
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("model_name", model.getModelCode());
            if (model.getApiUrl() != null) config.put("api_url", model.getApiUrl());
            if (model.getMaxTokens() != null) config.put("max_tokens", model.getMaxTokens());
            if (model.getExtConfig() != null) config.put("ext_config", model.getExtConfig());
            // 解析 API key 引用名 → 真实 key
            if (model.getApiKeyRef() != null) {
                String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());
                if (apiKey != null) {
                    config.put("api_key", apiKey);
                }
            }
            LOGGER.info("Resolved reranker model config: modelCode={}", model.getModelCode());
            return config;
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve reranker model config", e);
            return null;
        }
    }

    /** HyDE 生效判定：请求级显式覆盖优先，未传时跟随全局配置（默认关闭）。 */
    private boolean isHydeEnabled(SearchRequest request) {
        return request != null && request.getEnableHyde() != null
                ? request.getEnableHyde() : enableHyde;
    }

    /** 下发给 Python 增强接口的 LLM 配置；解析组件缺失或模型未配置时返回 null（保守降级）。 */
    private Map<String, Object> resolveLlmModelConfig(List<Long> kbIds) {
        return llmModelConfigResolver == null ? null : llmModelConfigResolver.resolve(kbIds);
    }

    // ---- P1 新增：参数验证与转换 ----

    // ---- v1.3 新增：filters + exclude 合并翻译（OpenSearch 一路） ----

    /**
     * 合并 filters(must) 和 exclude(must_not) 为 OpenSearch bool DSL。
     */
    private Map<String, Object> buildOpenSearchFilter(Map<String, Object> filters, Map<String, Object> exclude) {
        List<Map<String, Object>> must = translateToOpenSearchClauses(filters);
        List<Map<String, Object>> mustNot = translateToOpenSearchClauses(exclude);
        if (must.isEmpty() && mustNot.isEmpty()) {
            must.add(Map.of("match_all", Collections.emptyMap()));
        }
        if ((must.isEmpty() && mustNot.isEmpty()) || !must.isEmpty()) {
            Map<String, Object> boolQuery = new HashMap<>();
            if (!must.isEmpty()) {
                boolQuery.put("must", must);
            }
            if (!mustNot.isEmpty()) {
                boolQuery.put("must_not", mustNot);
            }
            return Map.of("bool", boolQuery);
        }
        return null;
    }

    /**
     * 将过滤条件 Map 翻译为 OpenSearch bool 子句列表。
     */
    private List<Map<String, Object>> translateToOpenSearchClauses(Map<String, Object> filterMap) {
        List<Map<String, Object>> clauses = new ArrayList<>();
        if (filterMap == null || filterMap.isEmpty()) {
            return clauses;
        }
        if (filterMap.containsKey("knowledgeTypes")) {
            Object value = filterMap.get("knowledgeTypes");
            if (value instanceof List) {
                clauses.add(Map.of("terms", Collections.singletonMap("knowledge_type", value)));
            }
        }
        if (filterMap.containsKey("tags")) {
            Object value = filterMap.get("tags");
            if (value instanceof List) {
                clauses.add(Map.of("terms", Collections.singletonMap("tags", value)));
            }
        }
        if (filterMap.containsKey("status")) {
            clauses.add(Map.of("term", Collections.singletonMap("status", Collections.singletonMap("value", filterMap.get("status")))));
        }
        if (filterMap.containsKey("parentId")) {
            Object value = filterMap.get("parentId");
            Long parentId = value instanceof Number ? ((Number) value).longValue()
                    : (value != null ? Long.parseLong(String.valueOf(value)) : null);
            clauses.add(Map.of("term", Collections.singletonMap("parent_id", parentId)));
        }
        // P1 新增：extAttrs 过滤（标准治理字段透传）
        if (filterMap.containsKey("extAttrs")) {
            Object extAttrsValue = filterMap.get("extAttrs");
            if (extAttrsValue instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> extAttrsMap = (Map<String, Object>) extAttrsValue;
                clauses.addAll(translateExtAttrsToOpenSearchClauses(extAttrsMap));
            }
        }
        return clauses;
    }

    /**
     * 将 extAttrs 子字段翻译为 OpenSearch DSL 子句。
     * 支持等值匹配（term）和 in 列表匹配（terms）。
     */
    private List<Map<String, Object>> translateExtAttrsToOpenSearchClauses(Map<String, Object> extAttrsMap) {
        List<Map<String, Object>> clauses = new ArrayList<>();
        for (Map.Entry<String, Object> entry : extAttrsMap.entrySet()) {
            Object value = entry.getValue();
            // 跳过 null 值：versionStatus、page 等治理字段在真实数据中可能为空
            if (value == null) {
                continue;
            }
            String fieldKey = "ext_attrs." + entry.getKey();
            if (value instanceof List) {
                clauses.add(Map.of("terms", Collections.singletonMap(fieldKey, value)));
            } else {
                clauses.add(Map.of("term", Collections.singletonMap(fieldKey, value)));
            }
        }
        return clauses;
    }

    // ---- P1 保留：旧版 translateToXxxFilter（向后兼容 - keyword 模式 single recall 使用） ----

    /**
     * 将过滤条件转换为 OpenSearch DSL 格式（仅 must 子句）。
     */
    private Map<String, Object> translateToOpenSearchFilter(Map<String, Object> filters) {
        List<Map<String, Object>> must = translateToOpenSearchClauses(filters);
        if (!must.isEmpty()) {
            return Map.of("bool", Map.of("must", must));
        }
        return null;
    }

    /**
     * 验证请求参数（过滤字段和排序字段的白名单检查）。
     *
     * <p>P2.1 起采用严格拒绝策略：未知过滤字段/操作符直接抛 {@code 400}，
     * 不再静默忽略，与 Python {@code filter_translator} 对齐。</p>
     */
    private void validateRequestParameters(SearchRequest request) {
        // 验证过滤字段（严格白名单，未知字段抛 400）
        SearchFilterWhitelist.validateFilterMap(request.getFilters());
        // v1.3 新增：验证排除过滤字段（复用同一白名单）
        SearchFilterWhitelist.validateFilterMap(request.getExclude());

        // 验证排序字段
        if (request.getSortBy() != null) {
            for (SearchRequest.SortByItem sortItem : request.getSortBy()) {
                if (!SearchFilterWhitelist.isSortFieldWhitelisted(sortItem.getField())) {
                    throw new com.airag.common.exception.BizException(
                            com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                            "Unknown sort field: " + sortItem.getField());
                }
            }
        }
    }

    /**
     * 应用排序策略（P2 新增）。
     * 若未指定排序，则按相关性得分降序排列。
     */
    private List<SearchHitVO> applySortBy(List<SearchHitVO> hits, List<SearchRequest.SortByItem> sortByList) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }

        List<SearchHitVO> sorted = new ArrayList<>(hits);

        for (int i = sortByList.size() - 1; i >= 0; i--) {
            SearchRequest.SortByItem sortItem = sortByList.get(i);
            String field = sortItem.getField();
            String order = sortItem.getOrder() == null ? "desc" : sortItem.getOrder();

            final String sortField = field;
            final boolean isAsc = "asc".equalsIgnoreCase(order);

            Comparator<SearchHitVO> comparator = null;
            if ("score".equals(sortField)) {
                comparator = Comparator.comparingDouble(h -> h.getScore() != null ? h.getScore() : 0.0);
            } else if ("rerankScore".equals(sortField)) {
                comparator = Comparator.comparingDouble(h -> h.getRerankScore() != null ? h.getRerankScore() : 0.0);
            } else if ("authority".equals(sortField)) {
                // E1/E3：按权威度（ext_attrs.authority，[0,1]）排序；缺失按 0
                if (authorityWeighting == null) {
                    authorityWeighting = new AuthorityWeighting();
                }
                final AuthorityWeighting aw = authorityWeighting;
                sorted = aw.sortByAuthority(sorted,
                        itemId -> {
                            try {
                                return knowledgeItemRepository.findExtAttrs(itemId);
                            } catch (Exception e) {
                                LOGGER.debug("【搜索排序】读取 authority 失败 | itemId={} | err={}",
                                        itemId, e.getMessage());
                                return null;
                            }
                        }, isAsc);
                continue;
            } else if ("verified".equals(sortField) || "referenceCount".equals(sortField)) {
                // ext_attrs 标准键排序：verified 布尔标记 / referenceCount 数值；缺失按 0
                final String attrKey = sortField;
                final boolean isFlag = "verified".equals(attrKey);
                sorted = ExtAttrSortSupport.sortByExtAttr(sorted, this::loadExtAttrsSafely,
                        json -> isFlag
                                ? ExtAttrSortSupport.readFlag(json, attrKey)
                                : ExtAttrSortSupport.readNumber(json, attrKey),
                        isAsc);
                continue;
            } else if ("createdAt".equals(sortField) || "updatedAt".equals(sortField)) {
                // 暂不处理时间排序（需从数据库查询）
                LOGGER.debug("【搜索排序】暂不支持时间字段排序");
                continue;
            } else {
                LOGGER.debug("【搜索排序】排序字段未支持 | field={}", sortField);
                continue;
            }

            if (comparator != null) {
                if (!isAsc) {
                    comparator = comparator.reversed();
                }
                sorted.sort(comparator);
            }
        }

        // 兜底：确保相关性分数始终作为二级排序
        if (!sortByList.stream().anyMatch(s -> "score".equals(s.getField()))) {
            sorted.sort(Comparator.comparingDouble(
                (SearchHitVO h) -> h.getScore() != null ? h.getScore() : 0.0
            ).reversed());
        }

        return sorted;
    }

    /** 读取 item 的 ext_attrs JSON，异常时返回 null（排序退化为按 0 处理）。 */
    private String loadExtAttrsSafely(Long itemId) {
        try {
            return knowledgeItemRepository.findExtAttrs(itemId);
        } catch (Exception e) {
            LOGGER.debug("【搜索排序】读取 ext_attrs 失败 | itemId={} | err={}", itemId, e.getMessage());
            return null;
        }
    }

    /**
     * 应用结果视图转换（P1 新增）。
     * snippet 视图：返回基础字段
     * structured 视图：包含 typedAttributes 和 metadata
     */
    private List<SearchHitVO> applyResultView(List<SearchHitVO> hits, String resultViewStr, List<String> returnFields) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }

        SearchFilterWhitelist.ResultViewType resultView =
                resultViewStr != null ? SearchFilterWhitelist.ResultViewType.valueOf(resultViewStr.toUpperCase())
                        : SearchFilterWhitelist.getDefaultResultView();

        switch (resultView) {
            case SNIPPET:
                // 简约视图：保留 matchReasons，清除 typedAttributes 和其他 metadata
                for (SearchHitVO hit : hits) {
                    Map<String, Object> existingMeta = hit.getMetadata();
                    hit.setTypedAttributes(null);
                    if (existingMeta != null && existingMeta.containsKey("matchReasons")) {
                        Map<String, Object> slimMeta = new LinkedHashMap<>();
                        slimMeta.put("matchReasons", existingMeta.get("matchReasons"));
                        hit.setMetadata(slimMeta);
                    } else {
                        hit.setMetadata(null);
                    }
                }
                break;

            case STRUCTURED:
                // 结构化视图：填充 typedAttributes 和 metadata
                for (SearchHitVO hit : hits) {
                    populateStructuredFields(hit, returnFields);
                }
                break;
        }

        return hits;
    }

    /**
     * 填充结构化字段：typedAttributes（来自 kb_item.ext_attrs）和 metadata。
     */
    private void populateStructuredFields(SearchHitVO hit, List<String> returnFields) {
        Map<String, Object> typedAttrs = new java.util.HashMap<>();
        Map<String, Object> metadata = hit.getMetadata() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(hit.getMetadata());

        // P1: 按调用方声明的 returnFields 提取 ext_attrs，无需平台侧白名单
        try {
            if (returnFields != null && !returnFields.isEmpty()) {
                String extAttrsJson = knowledgeItemRepository.findExtAttrs(Long.valueOf(hit.getItemId()));
                if (extAttrsJson != null && !extAttrsJson.isEmpty()) {
                    Map<String, Object> extAttrsMap = JSONUtil.parseObj(extAttrsJson);
                    if (extAttrsMap != null && !extAttrsMap.isEmpty()) {
                        for (String field : returnFields) {
                            if (extAttrsMap.containsKey(field)) {
                                typedAttrs.put(field, extAttrsMap.get(field));
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("【搜索结果】解析 ext_attrs 失败 | itemId={} | error={}", hit.getItemId(), e.getMessage());
        }

        // metadata 中记录召回来源（从 highlights 中提取）
        if (hit.getHighlights() != null) {
            metadata.put("recall_sources", hit.getHighlights());
        }

        hit.setTypedAttributes(typedAttrs);
        hit.setMetadata(metadata);

        LOGGER.debug("【搜索结果】填充结构化字段 | itemId={} | typedAttrs={} | hasMetadata={}",
                hit.getItemId(), typedAttrs.size(), !metadata.isEmpty());
    }

    // ---- v1.6 知识新鲜度衰减 ----

    /** 新鲜度预设枚举，将自然语言语义映射为衰减参数组合。 */
    enum FreshnessPreset {
        /** 实时知识：7天半衰期，指数衰减，0.5 以下过滤 */
        REALTIME("EXP", 7, 0.2, 0.5),
        /** 近期知识：90天半衰期，指数衰减，0.3 以下过滤 */
        RECENT("EXP", 90, 0.2, 0.3),
        /** 标准知识：365天半衰期，指数衰减，不过滤（默认） */
        STANDARD("EXP", 365, 0.2, 0.0),
        /** 长期知识：730天线性衰减，不过滤 */
        LONGTERM("LINEAR", 730, 0.2, 0.0),
        /** 永久知识：不衰减 */
        PERMANENT("NONE", 365, 0.0, 0.0);

        final String decayModel;
        final int decayHalfLifeDays;
        final double staleThreshold;
        final double minFreshness;

        FreshnessPreset(String decayModel, int decayHalfLifeDays, double staleThreshold, double minFreshness) {
            this.decayModel = decayModel;
            this.decayHalfLifeDays = decayHalfLifeDays;
            this.staleThreshold = staleThreshold;
            this.minFreshness = minFreshness;
        }

        static FreshnessPreset fromName(String name) {
            if (name == null || name.isBlank()) return null;
            for (FreshnessPreset p : values()) {
                if (p.name().equalsIgnoreCase(name.trim())) return p;
            }
            LOGGER.warn("【新鲜度衰减】未知预设值 {}，已忽略", name);
            return null;
        }
    }

    // ---- v1.7 检索意图预设 ----

    /** 检索意图预设枚举，将自然语言意图映射为检索参数组合。 */
    enum SearchIntentPreset {
        /** 精确检索：严格匹配，向量权重更高 */
        PRECISE("hybrid", true, 0.60, 0.25, 0.15, 0.10, 0.05, 20, 25, 15, 5, 10, 5, 0.0, 0.05),
        /** 全貌浏览：广泛搜索，标题权重更高，返回更多结果 */
        OVERVIEW("hybrid", false, 0.40, 0.30, 0.30, 0.10, 0.05, 50, 50, 50, 20, 30, 30, 0.0, 0.05),
        /** 故障排查：关键词为主，精确匹配错误信息 */
        TROUBLESHOOT("keyword", true, 0.20, 0.60, 0.20, 0.05, 0.05, 20, 50, 20, 5, 10, 10, 0.0, 0.05),
        /** 快速事实：向量为主，少量精准结果 */
        QUICK_FACT("vector", false, 0.80, 0.10, 0.10, 0.05, 0.05, 10, 0, 0, 0, 3, 3, 0.0, 0.05),
        /** 平衡检索：默认参数，均衡多路召回 */
        BALANCED("hybrid", true, 0.50, 0.35, 0.15, 0.10, 0.05, 20, 20, 15, 10, 10, 10, 0.0, 0.05);

        final String searchMode;
        final boolean needRerank;
        final double weightVector;
        final double weightBm25;
        final double weightTitle;
        final double weightEntity;
        final double weightTag;
        final int vectorTopK;
        final int bm25TopK;
        final int titleTopK;
        final int entityTopK;
        final int tagTopK;
        final int rerankTopN;
        final double scoreThreshold;
        final double multiHitBonus;

        SearchIntentPreset(String searchMode, boolean needRerank,
                           double weightVector, double weightBm25, double weightTitle, double weightEntity,
                           double weightTag,
                           int vectorTopK, int bm25TopK, int titleTopK, int entityTopK, int tagTopK,
                           int rerankTopN, double scoreThreshold, double multiHitBonus) {
            this.searchMode = searchMode;
            this.needRerank = needRerank;
            this.weightVector = weightVector;
            this.weightBm25 = weightBm25;
            this.weightTitle = weightTitle;
            this.weightEntity = weightEntity;
            this.weightTag = weightTag;
            this.vectorTopK = vectorTopK;
            this.bm25TopK = bm25TopK;
            this.titleTopK = titleTopK;
            this.entityTopK = entityTopK;
            this.tagTopK = tagTopK;
            this.rerankTopN = rerankTopN;
            this.scoreThreshold = scoreThreshold;
            this.multiHitBonus = multiHitBonus;
        }

        static SearchIntentPreset fromName(String name) {
            if (name == null || name.isBlank()) return null;
            for (SearchIntentPreset p : values()) {
                if (p.name().equalsIgnoreCase(name.trim())) return p;
            }
            LOGGER.warn("【检索意图】未知预设值 {}，使用默认参数", name);
            return null;
        }
    }

    /** 默认衰减函数模型 */
    private static final String DEFAULT_DECAY_MODEL = "EXP";
    /** 默认半衰期天数 */
    private static final int DEFAULT_DECAY_HALF_LIFE_DAYS = 365;
    /** 默认初始可信度 */
    private static final double DEFAULT_INITIAL_CONFIDENCE = 1.0;
    /** 默认过时阈值 */
    private static final double DEFAULT_STALE_THRESHOLD = 0.2;
    /** FRESH 阈值 */
    private static final double FRESH_THRESHOLD = 0.6;
    /** 高斯衰减 sigma 系数：sqrt(2 * ln(2)) ≈ 1.17741 */
    private static final double GAUSS_SIGMA_COEFFICIENT = 1.17741;

    /**
     * 对检索结果应用新鲜度衰减。
     *
     * <p>参数优先级（高到低）：</p>
     * <ol>
     *   <li>item ext_attrs 中的显式衰减参数</li>
     *   <li>检索请求中的显式参数（minFreshness）</li>
     *   <li>freshnessPreset 预设对应的默认参数</li>
     *   <li>全局默认值</li>
     * </ol>
     *
     * @param hits 检索结果列表
     * @param freshnessPreset 新鲜度预设名（realtime/recent/standard/longterm/permanent），可为 null
     * @param minFreshness 显式最小新鲜度阈值，可为 null
     */
    private List<SearchHitVO> applyFreshnessDecay(List<SearchHitVO> hits, String freshnessPreset, Double minFreshness) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }

        // 1. 批量加载 item 实体
        List<Long> itemIds = hits.stream()
                .map(h -> {
                    try { return Long.valueOf(h.getItemId()); }
                    catch (NumberFormatException e) { return null; }
                })
                .filter(id -> id != null)
                .distinct()
                .collect(Collectors.toList());

        Map<Long, KnowledgeItemEntity> entityMap = Collections.emptyMap();
        if (!itemIds.isEmpty()) {
            try {
                List<KnowledgeItemEntity> entities = knowledgeItemRepository.selectBatchIds(itemIds);
                if (entities != null) {
                    entityMap = entities.stream()
                            .filter(e -> e != null && e.getId() != null)
                            .collect(Collectors.toMap(KnowledgeItemEntity::getId, e -> e, (a, b) -> a));
                }
            } catch (Exception e) {
                LOGGER.warn("【新鲜度衰减】批量查询知识对象失败，跳过衰减 | error={}", e.getMessage());
            }
        }

        LocalDateTime now = LocalDateTime.now();

        // 0. 解析 freshnessPreset 预设 → 获取预设默认参数（优先级低于显式参数和 item ext_attrs）
        FreshnessPreset preset = FreshnessPreset.fromName(freshnessPreset);
        String presetDecayModel = null;
        int presetDecayHalfLifeDays = DEFAULT_DECAY_HALF_LIFE_DAYS;
        double presetStaleThreshold = DEFAULT_STALE_THRESHOLD;
        double presetMinFreshness = 0.0;
        if (preset != null) {
            presetDecayModel = preset.decayModel;
            presetDecayHalfLifeDays = preset.decayHalfLifeDays;
            presetStaleThreshold = preset.staleThreshold;
            presetMinFreshness = preset.minFreshness;
            LOGGER.info("【新鲜度衰减】预设生效 | preset={} | decayModel={} | halfLife={}d | staleThreshold={} | minFreshness={}",
                    preset.name(), presetDecayModel, presetDecayHalfLifeDays, presetStaleThreshold, presetMinFreshness);
        }

        // 显式 minFreshness 优先于预设 minFreshness
        double effectiveMinFreshness = minFreshness != null ? minFreshness : presetMinFreshness;

        List<SearchHitVO> result = new ArrayList<>();

        for (SearchHitVO hit : hits) {
            Long itemId;
            try {
                itemId = Long.valueOf(hit.getItemId());
            } catch (NumberFormatException e) {
                // 无法解析 itemId，默认不衰减
                hit.setFreshness(1.0);
                hit.setStaleness("FRESH");
                hit.setStalenessWarning(null);
                hit.setDecayModel("NONE");
                hit.setAgeDays(0L);
                result.add(hit);
                continue;
            }

            KnowledgeItemEntity entity = entityMap.get(itemId);

            // 解析衰减参数（优先级：item ext_attrs > preset > 全局默认值）
            String decayModel = presetDecayModel != null ? presetDecayModel : DEFAULT_DECAY_MODEL;
            int decayHalfLifeDays = presetDecayHalfLifeDays;
            double initialConfidence = DEFAULT_INITIAL_CONFIDENCE;
            double staleThreshold = presetStaleThreshold;
            LocalDateTime createdAt = null;

            if (entity != null) {
                createdAt = entity.getCreatedAt();
                String extAttrsJson = entity.getExtAttrs();
                if (extAttrsJson != null && !extAttrsJson.isEmpty()) {
                    try {
                        Map<String, Object> extMap = JSONUtil.parseObj(extAttrsJson);
                        if (extMap.containsKey("decayModel")) {
                            decayModel = String.valueOf(extMap.get("decayModel"));
                        }
                        if (extMap.containsKey("decayHalfLifeDays")) {
                            Object v = extMap.get("decayHalfLifeDays");
                            decayHalfLifeDays = v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v));
                        }
                        if (extMap.containsKey("initialConfidence")) {
                            Object v = extMap.get("initialConfidence");
                            initialConfidence = v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(String.valueOf(v));
                        }
                        if (extMap.containsKey("staleThreshold")) {
                            Object v = extMap.get("staleThreshold");
                            staleThreshold = v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(String.valueOf(v));
                        }
                    } catch (Exception e) {
                        LOGGER.debug("【新鲜度衰减】解析 ext_attrs 失败，使用默认值 | itemId={}", itemId);
                    }
                }
            }

            // 计算 ageDays
            long ageDays = 0L;
            if (createdAt != null) {
                ageDays = Math.max(0, ChronoUnit.DAYS.between(createdAt, now));
            }

            // 计算 freshness
            double freshness = computeFreshness(decayModel, ageDays, decayHalfLifeDays, initialConfidence);

            // 判定 staleness
            String staleness;
            if ("NONE".equalsIgnoreCase(decayModel)) {
                staleness = "FRESH";
            } else if (freshness >= FRESH_THRESHOLD) {
                staleness = "FRESH";
            } else if (freshness >= staleThreshold) {
                staleness = "AGING";
            } else {
                staleness = "STALE";
            }

            // 生成人类可读提示
            String stalenessWarning = null;
            if ("AGING".equals(staleness)) {
                stalenessWarning = String.format("该知识已创建 %d 天，可信度已衰减至 %.0f%%，建议关注", ageDays, freshness * 100);
            } else if ("STALE".equals(staleness)) {
                stalenessWarning = String.format("该知识已创建 %d 天，可信度已衰减至 %.0f%%，建议更新", ageDays, freshness * 100);
            }

            // 填充新鲜度元数据
            hit.setFreshness(Math.round(freshness * 10000.0) / 10000.0);
            hit.setStaleness(staleness);
            hit.setStalenessWarning(stalenessWarning);
            hit.setDecayModel(decayModel);
            hit.setDecayHalfLifeDays(decayHalfLifeDays);
            hit.setInitialConfidence(initialConfidence);
            hit.setStaleThreshold(staleThreshold);
            hit.setCreatedAt(createdAt != null ? createdAt.toString() : null);
            hit.setAgeDays(ageDays);

            // 乘积式调整得分
            if (!"NONE".equalsIgnoreCase(decayModel)) {
                if (hit.getScore() != null) {
                    hit.setScore(Math.round(hit.getScore() * freshness * 10000.0) / 10000.0);
                }
                if (hit.getRerankScore() != null) {
                    hit.setRerankScore(Math.round(hit.getRerankScore() * freshness * 10000.0) / 10000.0);
                }
            }

            // effectiveMinFreshness 过滤（显式参数 > preset > 0 不过滤）
            if (effectiveMinFreshness > 0 && freshness < effectiveMinFreshness) {
                LOGGER.debug("【新鲜度衰减】过滤过时知识 | itemId={} | freshness={} | effectiveMinFreshness={}", itemId, freshness, effectiveMinFreshness);
                continue;
            }

            result.add(hit);
        }

        // 按调整后的 score 降序重排（如果没有显式 sortBy）
        result.sort(Comparator.comparingDouble(
                (SearchHitVO h) -> h.getScore() != null ? h.getScore() : 0.0
        ).reversed());

        LOGGER.info("【新鲜度衰减】完成 | 输入={} | 输出={} | 过滤={}", hits.size(), result.size(), hits.size() - result.size());
        return result;
    }

    /** 权威源分层裁决：同源副本去重 + 近分权威破局 + 每源配额。 */
    private List<SearchHitVO> applyAuthorityArbitration(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        Map<Long, KnowledgeItemEntity> entityMap = loadHitEntities(hits);
        SourceAuthorityArbiter.Options opts = new SourceAuthorityArbiter.Options(
                authorityTieDelta, authorityMinGap, authorityMaxPerSource, 3);
        return new SourceAuthorityArbiter().arbitrate(hits, entityMap, opts);
    }

    /** 查询懒触发维护信号采集与上报：只投递低敏信号，开单/通知由应用层异步执行。 */
    private void reportMaintenanceSignals(List<SearchHitVO> hits) {
        if (knowledgeMaintenanceSink == null || hits == null || hits.isEmpty()) {
            return;
        }
        try {
            Map<Long, KnowledgeItemEntity> entityMap = loadHitEntities(hits);
            MaintenanceSignalCollector.Options opts = new MaintenanceSignalCollector.Options(
                    maintenanceTicketOnAging, maintenanceConflictAuthorityGap, maintenanceMaxSignals);
            List<KnowledgeMaintenanceSignal> signals =
                    new MaintenanceSignalCollector().collect(hits, entityMap, opts);
            if (!signals.isEmpty()) {
                knowledgeMaintenanceSink.accept(signals);
            }
        } catch (Exception e) {
            LOGGER.warn("【知识维护工单】信号采集失败（已降级）| msg={}", e.getMessage());
        }
    }

    /** 批量加载本轮命中对应的知识对象（一次 IN 查询，失败降级为空表）。 */
    private Map<Long, KnowledgeItemEntity> loadHitEntities(List<SearchHitVO> hits) {
        List<Long> itemIds = hits.stream()
                .map(h -> {
                    try { return Long.valueOf(h.getItemId()); }
                    catch (NumberFormatException | NullPointerException e) { return null; }
                })
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (itemIds.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            List<KnowledgeItemEntity> entities = knowledgeItemRepository.selectBatchIds(itemIds);
            if (entities == null) {
                return Collections.emptyMap();
            }
            return entities.stream()
                    .filter(e -> e != null && e.getId() != null)
                    .collect(Collectors.toMap(KnowledgeItemEntity::getId, e -> e, (a, b) -> a));
        } catch (Exception e) {
            LOGGER.warn("【知识治理】批量查询知识对象失败，已降级 | error={}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    // ---- GraphRAG 实体名提取 ----

    /** 实体名提取用停用词 */
    private static final Set<String> ENTITY_STOP_WORDS = Set.of(
        "的", "是", "了", "在", "和", "与", "或", "到", "对", "把", "被", "从", "让",
        "这", "那", "哪", "什么", "怎么", "如何", "为什么", "哪个", "有哪些",
        "一个", "一下", "一些", "一条", "一", "有", "没", "不", "都", "也",
        "可以", "能", "会", "要", "需要", "应该", "请", "帮", "给",
        "我", "你", "他", "她", "它", "们", "这个", "那个",
        "the", "a", "an", "is", "are", "was", "were", "of", "in", "on", "at", "to", "for",
        "with", "by", "from", "and", "or", "not", "this", "that", "what", "which",
        "who", "how", "where", "when", "why", "it", "its", "be", "has", "have",
        "查询", "查找", "搜索", "列出", "显示", "告诉我", "请问", "关于"
    );

    /** 中文实体候选最小/最大字符数 */
    private static final int ENTITY_MIN_CHARS = 2;
    private static final int ENTITY_MAX_CHARS = 20;

    /** jieba 分词器（线程安全） */
    private static final JiebaSegmenter SEGMENTER = new JiebaSegmenter();

    /** 英文/混合 token 检测用正则 */
    private static final Pattern ALPHA_PATTERN = Pattern.compile("[a-zA-Z0-9_\\-]");

    /**
     * 从用户查询中提取实体名候选，用于 Neo4j 实体锚定检索。
     *
     * <p>策略与 Python _extract_entity_candidates() 保持一致：
     * <ol>
     *   <li>jieba 精确模式分词</li>
     *   <li>过滤停用词和过短/过长 token</li>
     *   <li>英文/混合 token 保留原有逻辑（小写去重）</li>
     * </ol>
     */
    private List<String> extractEntityNames(String query) {
        if (query == null || query.isBlank()) {
            return Collections.emptyList();
        }

        // 1. jieba 精确模式分词
        List<String> words = SEGMENTER.sentenceProcess(query.trim());

        List<String> candidates = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (String word : words) {
            String w = word.trim();
            if (w.isEmpty()) {
                continue;
            }
            // 过滤过短/过长 token
            if (w.length() < ENTITY_MIN_CHARS || w.length() > ENTITY_MAX_CHARS) {
                continue;
            }
            // 过滤停用词
            if (ENTITY_STOP_WORDS.contains(w)) {
                continue;
            }

            // 英文/混合 token（含字母数字下划线连字符）：小写去重
            if (ALPHA_PATTERN.matcher(w).find()) {
                String low = w.toLowerCase();
                if (seen.add(low)) {
                    candidates.add(w);
                }
            } else {
                // 纯中文 token：直接去重加入
                if (seen.add(w)) {
                    candidates.add(w);
                }
            }
        }

        LOGGER.debug("【实体候选】query={} | candidates={}", query, candidates.size() > 20 ? candidates.subList(0, 20) : candidates);
        return candidates.size() > 20 ? candidates.subList(0, 20) : candidates;
    }

    // ---- v1.7 分块上下文窗口 ----

    /**
     * 为每个 SearchHitVO 扩展上下文窗口分块内容。
     * v1.7 原逻辑：按 chunkNo 取命中块前后各 N 个物理相邻块。
     * v1.7.1 优化：若命中块带 sectionTitle，则升级为「同节展开」——
     * 取该 item 下同一 sectionTitle 的全部 chunk（语义连贯，更接近 parent-block），
     * 避免按 chunkNo 物理相邻造成的跨章节截断；无 sectionTitle 时回退到 chunkNo 窗口。
     */
    private List<SearchHitVO> applyContextWindow(List<SearchHitVO> hits, Integer contextWindow) {
        if (hits == null || hits.isEmpty() || contextWindow == null || contextWindow <= 0) {
            return hits;
        }

        int window = Math.min(contextWindow, 20); // 限制最多前后各 20 个分块避免过大
        // 同节展开安全上限：单节 chunk 数超过此值视为异常（如整篇文档共用一个标题），回退 chunkNo 窗口
        final int MAX_SECTION_CHUNKS = 50;

        for (SearchHitVO hit : hits) {
            try {
                Long itemId = Long.valueOf(hit.getItemId());
                Integer chunkNo = hit.getChunkNo();
                if (itemId == null || chunkNo == null) continue;

                // 上下文展开必须锁定命中块所属版本，避免同一文档多版本共存时把历史版本
                // 的相邻/同节分片拼进当前答案（蓝绿切换期间同样保持版本内自洽）。
                Integer versionNo = hit.getVersionNo();
                // 取命中块自身，获取权威 sectionTitle（以 DB 为准，不依赖 VO 映射）
                ItemChunkEntity hitChunk = knowledgeItemRepository.findChunkByItemIdAndChunkNo(itemId, chunkNo, versionNo);
                if (versionNo == null && hitChunk != null) {
                    versionNo = hitChunk.getVersionNo();
                }
                String sectionTitle = (hitChunk != null) ? hitChunk.getSectionTitle() : null;

                List<ItemChunkEntity> windowChunks;
                String expansionMode;

                if (sectionTitle != null && !sectionTitle.isBlank()) {
                    // v1.7.1: 同节展开 —— 取同一 sectionTitle 的全部 chunk（语义完整的小节）
                    List<ItemChunkEntity> sectionChunks =
                            knowledgeItemRepository.listChunksByItemIdAndSectionTitle(itemId, sectionTitle, versionNo);
                    if (sectionChunks != null && !sectionChunks.isEmpty()
                            && sectionChunks.size() <= MAX_SECTION_CHUNKS) {
                        windowChunks = sectionChunks;
                        expansionMode = "section";
                    } else {
                        // 单节过大或为空 → 回退 chunkNo 窗口
                        windowChunks = null;
                        expansionMode = "chunkNo";
                    }
                } else {
                    windowChunks = null;
                    expansionMode = "chunkNo";
                }

                if (windowChunks == null || windowChunks.isEmpty()) {
                    int fromChunkNo = Math.max(1, chunkNo - window);
                    int toChunkNo = chunkNo + window;
                    windowChunks = knowledgeItemRepository
                            .listChunksByItemIdAndChunkNoRange(itemId, fromChunkNo, toChunkNo, versionNo);
                    expansionMode = "chunkNo";
                }

                if (windowChunks == null || windowChunks.isEmpty()) continue;

                StringBuilder expanded = new StringBuilder();
                for (ItemChunkEntity chunk : windowChunks) {
                    if (chunk.getChunkText() == null || chunk.getChunkText().isEmpty()) continue;
                    if (expanded.length() > 0) expanded.append("\n---\n");
                    // 标记当前命中分块
                    if (chunk.getChunkNo() != null && chunk.getChunkNo().equals(chunkNo)) {
                        expanded.append("【命中分块 #").append(chunk.getChunkNo()).append("】\n");
                    } else {
                        expanded.append("[上下文分块 #").append(chunk.getChunkNo()).append("]\n");
                    }
                    expanded.append(chunk.getChunkText());
                }
                hit.setSnippet(expanded.toString());

                // 在 metadata 中记录上下文窗口信息
                if (hit.getMetadata() == null) {
                    hit.setMetadata(new LinkedHashMap<>());
                }
                Map<String, Object> ctxInfo = new LinkedHashMap<>();
                ctxInfo.put("contextWindow", window);
                ctxInfo.put("expansionMode", expansionMode);
                if (versionNo != null) ctxInfo.put("versionNo", versionNo);
                if (sectionTitle != null) ctxInfo.put("sectionTitle", sectionTitle);
                ctxInfo.put("returnedChunks", windowChunks.size());
                ctxInfo.put("matchedChunkNo", chunkNo);
                hit.getMetadata().put("contextWindow", ctxInfo);

            } catch (Exception e) {
                LOGGER.warn("【上下文窗口】扩展失败 itemId={} chunkNo={}", hit.getItemId(), hit.getChunkNo(), e);
            }
        }

        LOGGER.info("【上下文窗口】完成 | hits={} | window={}", hits.size(), window);
        return hits;
    }

    /**
     * 根据衰减模型计算当前新鲜度。
     *
     * <p><b>为什么是 public</b>：保留期与自动归档（能力 3）需要判断「这条数据是否已过时」，
     * 必须与检索接口给出 {@code staleness} 的口径完全一致。若不共用这个方法而各写一份，
     * 会出现「检索说 FRESH、却被归档策略当成 STALE 删掉」这种自相矛盾的行为。</p>
     */
    public static double computeFreshness(String decayModel, long ageDays, int decayHalfLifeDays, double initialConfidence) {
        if ("NONE".equalsIgnoreCase(decayModel)) {
            return initialConfidence;
        }

        if (ageDays <= 0) {
            return initialConfidence;
        }

        double halfLife = Math.max(1, decayHalfLifeDays);

        switch (decayModel.toUpperCase()) {
            case "EXP":
                // freshness = initialConfidence * 0.5^(ageDays / halfLife)
                return initialConfidence * Math.pow(0.5, (double) ageDays / halfLife);

            case "GAUSS":
                // sigma = halfLife / sqrt(2 * ln(2)) ≈ halfLife / 1.17741
                // freshness = initialConfidence * exp(-ageDays^2 / (2 * sigma^2))
                double sigma = halfLife / GAUSS_SIGMA_COEFFICIENT;
                return initialConfidence * Math.exp(-1.0 * ageDays * ageDays / (2.0 * sigma * sigma));

            case "LOGISTIC":
                // freshness = initialConfidence / (1 + exp(10 * (ageDays - halfLife) / halfLife))
                return initialConfidence / (1.0 + Math.exp(10.0 * (ageDays - halfLife) / halfLife));

            case "LINEAR":
                // totalLifeDays = 2 * halfLife
                // freshness = initialConfidence * max(0, 1 - ageDays / totalLifeDays)
                double totalLifeDays = 2.0 * halfLife;
                return initialConfidence * Math.max(0.0, 1.0 - (double) ageDays / totalLifeDays);

            default:
                LOGGER.warn("【新鲜度衰减】未知衰减模型 {}，使用 EXP 降级", decayModel);
                return initialConfidence * Math.pow(0.5, (double) ageDays / halfLife);
        }
    }

    // ---- 融合临时结构 ----

    /**
     * 融合作业中的中间结果。
     */
    private class MergedHit {
        private final SearchHitVO bestHit;
        private final Map<String, Double> sourceScores = new LinkedHashMap<>();
        private int hitCount;
        private final double mhBonus;

        MergedHit(SearchHitVO hit) {
            this.bestHit = hit;
            this.hitCount = 1;
            this.mhBonus = multiHitBonus;
        }

        String getItemId() { return bestHit.getItemId(); }

        void recordHitCount() { this.hitCount++; }

        void addSourceScore(String source, double score) {
            sourceScores.merge(source, score, Double::sum);
        }

        double getFusedScore() {
            double total = sourceScores.values().stream().mapToDouble(Double::doubleValue).sum();
            if (hitCount > 1) total += mhBonus * (hitCount - 1);
            return Math.min(total, 1.0);
        }

        SearchHitVO toHitVO() {
            bestHit.setScore(getFusedScore());
            bestHit.setHighlights(new ArrayList<>(sourceScores.keySet()));
            // v1.7 匹配原因：将每路召回的 source→weightedScore 写入 metadata
            Map<String, Object> matchReasons = new LinkedHashMap<>();
            for (Map.Entry<String, Double> entry : sourceScores.entrySet()) {
                matchReasons.put(entry.getKey(), entry.getValue());
            }
            matchReasons.put("hitCount", hitCount);
            matchReasons.put("multiHitBonus", mhBonus);
            if (bestHit.getMetadata() == null) {
                bestHit.setMetadata(new LinkedHashMap<>());
            }
            bestHit.getMetadata().put("matchReasons", matchReasons);
            return bestHit;
        }
    }
}
