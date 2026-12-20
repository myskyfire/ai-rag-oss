package com.airag.application.search;

import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.service.SearchDomainService;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.framework.cache.SearchCacheGateway;
import com.airag.framework.cache.SearchCacheKeyBuilder;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.gateway.ImageUrlBackfillService;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 检索用例。
 *
 * <p>设计依据：{@code RAG检索与问答链路详细设计文档.md}。
 * 缓存部分依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1。</p>
 *
 * <p><b>缓存策略（改动前请先读完）</b>：</p>
 * <ol>
 *   <li>默认关闭（{@code rag.search.cache.enabled=false}），关闭时链路与原来完全一致。</li>
 *   <li>fail-open：Redis 任何异常都退化为不走缓存，检索照常返回。</li>
 *   <li>缓存命中时<b>仍然落 query_log</b>（标记 cache_hit=1）。理由：检索质量指标、
 *       成本核算、评测取样都依赖日志，跳过日志会让"命中率高的时候指标突然失真"。</li>
 *   <li>命中返回的结果会重建 queryLogId 并回填，保持前端反馈链路可用。</li>
 * </ol>
 */
@Component
public class SearchUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchUseCase.class);

    private final SearchDomainService searchDomainService;
    private final QueryLogRepository queryLogRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final SearchPermissionFilterService permissionFilterService;
    private final SearchCacheProperties cacheProperties;
    private final SearchCacheEligibility cacheEligibility;
    private final SearchCacheKeyBuilder cacheKeyBuilder;
    private final SearchParamsSnapshot paramsSnapshot;
    private final SearchCacheGateway cacheGateway;
    private final AclVersionService aclVersionService;
    private final SearchItemStatusFilter itemStatusFilter;

    /** 图片 URL 回填：用 field 注入避免改动构造签名（多个测试直接 new SearchUseCase）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ImageUrlBackfillService imageUrlBackfillService;

    /** 资源级 ACL 过滤：field 注入避免改动构造签名；缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemAclFilter itemAclFilter;

    /** 源端文档级 ACL 过滤（P3，fail-closed）：field 注入，缺失时跳过，保持构造签名兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SourceAclFilter sourceAclFilter;

    /** 审批发布态过滤（P1-7）：field 注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemReviewFilter itemReviewFilter;

    /** 文档级密级强制过滤（v2.2）：field 注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemClassificationFilter classificationFilter;

    /** §12 统一意图路由：field 注入，缺失时跳过，保持既有构造签名与单测兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private IntentRoutingService intentRoutingService;

    public SearchUseCase(SearchDomainService searchDomainService,
                         QueryLogRepository queryLogRepository,
                         KnowledgeBaseRepository knowledgeBaseRepository,
                         KnowledgeItemRepository knowledgeItemRepository,
                         SearchPermissionFilterService permissionFilterService,
                         SearchCacheProperties cacheProperties,
                         SearchCacheEligibility cacheEligibility,
                         SearchCacheKeyBuilder cacheKeyBuilder,
                         SearchParamsSnapshot paramsSnapshot,
                         SearchCacheGateway cacheGateway,
                         AclVersionService aclVersionService,
                         SearchItemStatusFilter itemStatusFilter) {
        this.searchDomainService = searchDomainService;
        this.queryLogRepository = queryLogRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.permissionFilterService = permissionFilterService;
        this.cacheProperties = cacheProperties;
        this.cacheEligibility = cacheEligibility;
        this.cacheKeyBuilder = cacheKeyBuilder;
        this.paramsSnapshot = paramsSnapshot;
        this.cacheGateway = cacheGateway;
        this.aclVersionService = aclVersionService;
        this.itemStatusFilter = itemStatusFilter;
    }

    public SearchResponse search(SearchRequest request) {
        // v1.2: knowledgeBaseCodes 优先于 knowledgeBaseIds
        resolveKnowledgeBaseIds(request);

        // 融合策略：请求未显式指定时，单知识库检索沿用 KB 级默认配置（默认 weighted）
        applyDefaultFusionStrategy(request);

        // 知识库访问授权：收敛到当前用户可见范围（public + member + owned - sensitive）
        applyAuthorizationFilter(request);
        normalizeItemScope(request);

        // §12 意图路由：判档必须在缓存键之前，档位才能进入缓存键，防止 chat/web 污染 kb 缓存。
        // 服务缺失（旧单测/未装配）时跳过，保持既有行为。
        IntentRoutingService.Decision intentDecision = intentRoutingService != null
            ? intentRoutingService.resolve(request) : null;
        boolean intentApplied = intentDecision != null && intentDecision.isApplied();

        // chat 档：纯聊天无需检索，短路返回空结果（跳过缓存与召回），回显意图。
        if (intentApplied && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.CHAT) {
            SearchResponse chat = new SearchResponse(request.getQuery(), 0, new ArrayList<>());
            intentRoutingService.echo(chat, intentDecision);
            LOGGER.info("【意图路由】chat 档跳过检索 | query={}", request.getQuery());
            return chat;
        }

        // 缓存键必须在 knowledgeBaseIds / itemIds 归一化之后计算，否则同一逻辑请求会算出不同键。
        // L3 专家模式不写/不读缓存（证据追链含定向召回，非确定性结果不应固化；设计文档 §6）。
        // web 档结果具有强时效性且不走 kb 召回，同样不进缓存。
        String cacheKey = resolveCacheKey(request);
        boolean expertMode = "EXPERT".equalsIgnoreCase(request.getQueryMode());
        boolean webMode = intentApplied && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.WEB;
        boolean cacheUsed = cacheKey != null && !expertMode && !webMode;

        if (cacheUsed) {
            SearchResponse cached = cacheGateway.get(cacheKey, SearchResponse.class);
            if (cached != null) {
                LOGGER.info("【检索缓存】cache=hit | key={} | hits={}",
                        cacheKey, cached.getHits() == null ? 0 : cached.getHits().size());
                // 缓存里可能是开关关闭时写入的未过滤结果，命中后仍需按当前状态过滤一次。
                // 这是「开关可运行时切换」的必要代价；查询是批量主键查询，成本可接受。
                applyItemStatusFilter(cached, request);
                // ACL 同理：权限规则变更后旧缓存可能仍含已被拒绝的文档，命中后必须重判一次。
                // 缓存版本失效负责"让键变化"，这里是"即使键没变也不放行"的第二道闸。
                applyItemAclFilter(cached);
                // 文档级密级同理：用户可见等级/文档密级可能在缓存写入后变更，命中后重判一次。
                applyClassificationFilter(cached);
                return respondFromCache(request, cached);
            }
        }

        long startMs = System.currentTimeMillis();
        SearchResponse response;
        if (webMode) {
            // §12 web 档：复用 WebSearchFacade 联网命中，不走知识库召回/重排。
            // 联网无结果时回退 kb 档原链路，避免联网失败变成空结果。
            java.util.List<com.airag.domain.search.vo.SearchHitVO> webHits =
                intentRoutingService.searchWeb(request.getQuery());
            if (webHits.isEmpty()) {
                LOGGER.warn("【意图路由】web 档无结果，回退 kb 档原链路 | query={}", request.getQuery());
                request.setIntent(com.airag.domain.search.vo.SearchIntent.KB.value());
                response = searchDomainService.search(request);
                webMode = false;
                // 缓存键是在 intent=web 时算的，回退后不复用该键，避免污染 kb 缓存
                cacheUsed = false;
            } else {
                response = new SearchResponse(request.getQuery(), webHits.size(), webHits);
            }
        } else {
            response = searchDomainService.search(request);
        }
        int latencyMs = (int) (System.currentTimeMillis() - startMs);

        // 意图回显：web 档即使回退 kb，仍标注原判定来源供 A/B 定位
        if (intentApplied) {
            intentRoutingService.echo(response, intentDecision);
        }

        decorateHits(request, response);

        // 条目状态 / 生命周期过滤（能力 3）：必须在回填缓存之前。
        // 若先回填再过滤，缓存里存的是未过滤结果，后续命中会绕过过滤直接返回，
        // 造成「同一请求时而过滤时而不过滤」的不可预测行为。
        applyItemStatusFilter(response, request);
        // 资源级 ACL 过滤：必须在回填缓存之前，与状态过滤器同一约束。
        applyItemAclFilter(response);
        // 文档级密级过滤：同样必须在回填缓存之前，避免把越权结果写进缓存。
        applyClassificationFilter(response);

        if (cacheUsed) {
            cacheGateway.put(cacheKey, response, cacheProperties.getTtlSeconds());
            LOGGER.info("【检索缓存】cache=miss，已回填 | key={} | ttl={}s | cost={}ms",
                    cacheKey, cacheProperties.getTtlSeconds(), latencyMs);
        } else {
            LOGGER.debug("【检索缓存】cache=bypass | query={}", request.getQuery());
        }

        // 内嵌图片动态签名：必须在缓存回填之后，避免把短时效 URL 写进缓存。
        if (imageUrlBackfillService != null) {
            imageUrlBackfillService.backfill(response.getHits());
        }

        // 写查询日志（命中/未命中都写，保证指标与成本核算连续）。
        // 走到这里一定是 miss —— 命中已在上方提前返回，故 cache_hit 固定为 false。
        try {
            Long queryLogId = saveQueryLog(request.getQuery(), "search",
                request.getKnowledgeBaseIds(),
                response.getHits(), latencyMs, request.getSearchMode(), false);
            response.setQueryLogId(queryLogId);
        } catch (Exception e) {
            LOGGER.warn("Failed to save query log", e);
        }
        return response;
    }

    /**
     * 命中缓存后的收尾：补 queryLogId、写日志，返回给调用方。
     *
     * <p>缓存里存的对象<u>不含</u> queryLogId（每次请求都是新的），所以必须重新落日志并重建。</p>
     */
    private SearchResponse respondFromCache(SearchRequest request, SearchResponse cached) {
        long startMs = System.currentTimeMillis();
        // 缓存里存的是 object_key，命中后重新签名短时效 URL（不污染缓存）
        if (imageUrlBackfillService != null) {
            imageUrlBackfillService.backfill(cached.getHits());
        }
        try {
            Long queryLogId = saveQueryLog(request.getQuery(), "search",
                request.getKnowledgeBaseIds(), cached.getHits(), 0,
                request.getSearchMode(), true);
            cached.setQueryLogId(queryLogId);
        } catch (Exception e) {
            LOGGER.warn("Failed to save query log for cache hit", e);
        }
        LOGGER.debug("【检索缓存】命中收尾耗时 {}ms", System.currentTimeMillis() - startMs);
        return cached;
    }

    /**
     * 计算缓存键。
     *
     * @return 可用键；返回 {@code null} 表示本次不走缓存（关闭 / 不适配 / 版本不可知）
     */
    private String resolveCacheKey(SearchRequest request) {
        if (!cacheEligibility.isCacheable(request)) {
            return null;
        }
        Long userId = PermissionHelper.getCurrentUserId();
        List<Long> kbIds = request.getKnowledgeBaseIds();
        long aclVersion = aclVersionService.resolveAclVersion(userId, kbIds);
        long contentVersion = aclVersionService.resolveContentVersion(kbIds);
        // 版本不可知 → 宁可不缓存，也不能冒越权风险
        if (!AclVersionService.isUsable(aclVersion) || !AclVersionService.isUsable(contentVersion)) {
            LOGGER.warn("【检索缓存】版本不可用，本次绕过缓存 | userId={}", userId);
            return null;
        }
        Map<String, Object> params = paramsSnapshot.of(request);
        return cacheKeyBuilder.buildKey(kbIds, request.getQuery(), params, aclVersion, contentVersion);
    }

    /** 为 hit 补齐高亮与 snippet 长度（命中缓存时也需要，因为缓存对象已包含，幂等无害）。 */
    private void decorateHits(SearchRequest request, SearchResponse response) {
        if (response.getHits() == null) {
            return;
        }
        String query = request.getQuery();
        for (SearchHitVO hit : response.getHits()) {
            if (hit.getHighlights() == null || hit.getHighlights().isEmpty()) {
                hit.setHighlights(extractKeywords(query));
            }
            if (hit.getSnippet() != null && hit.getSnippetLength() == null) {
                hit.setSnippetLength(hit.getSnippet().length());
            }
        }
    }

    /**
     * 按条目状态与生命周期过滤命中（能力 3，默认关闭）。
     *
     * <p>抽成独立方法是为了让「过滤发生在哪一步」在阅读时一眼可见——
     * 它必须在回填缓存之前，理由见调用处注释。</p>
     *
     * @param response 检索响应
     * @param request  原始请求，用于读取 {@code includeArchived}
     */
    private void applyItemStatusFilter(SearchResponse response, SearchRequest request) {
        if (response == null) {
            return;
        }
        if (!itemStatusFilter.isEnabled() && !itemStatusFilter.isLifecycleFilterEnabled()) {
            return;
        }
        boolean includeArchived = request != null && Boolean.TRUE.equals(request.getIncludeArchived());
        List<SearchHitVO> filtered = itemStatusFilter.filter(response.getHits(), includeArchived);
        if (filtered != response.getHits()) {
            response.setHits(filtered);
            // total 同步修正：否则会出现 hits 为 3 但 total 仍为 10 的矛盾
            response.setTotal(filtered == null ? 0 : filtered.size());
        }
    }

    /**
     * 资源级 ACL 过滤：剔除被显式 deny 的文档命中。
     *
     * <p>与状态过滤器一样同步修正 total，避免 hits 数量与 total 矛盾。</p>
     */
    private void applyItemAclFilter(SearchResponse response) {
        if (itemAclFilter == null || response == null || response.getHits() == null) {
            return;
        }
        List<SearchHitVO> filtered = itemAclFilter.filterItems(response.getHits());
        if (filtered != response.getHits()) {
            response.setHits(filtered);
            response.setTotal(filtered.size());
        }
        // 源端 ACL（P3）：在平台显式 deny 之后叠加，任一层拒绝即剔除。
        if (sourceAclFilter != null && response.getHits() != null) {
            List<SearchHitVO> sourceFiltered = sourceAclFilter.filter(response.getHits());
            if (sourceFiltered != response.getHits()) {
                response.setHits(sourceFiltered);
                response.setTotal(sourceFiltered.size());
            }
        }
        applyItemReviewFilter(response);
    }

    /** 审批发布态过滤：剔除未 published 的条目（P1-7，默认关闭）。 */
    private void applyItemReviewFilter(SearchResponse response) {
        if (itemReviewFilter == null || response == null || response.getHits() == null) {
            return;
        }
        List<SearchHitVO> filtered = itemReviewFilter.filter(response.getHits());
        if (filtered != response.getHits()) {
            response.setHits(filtered);
            response.setTotal(filtered.size());
        }
    }

    /**
     * 文档级密级过滤（v2.2，默认关闭）：剔除高于用户可见等级的文档命中。
     *
     * <p>与状态/ACL 过滤器一样同步修正 total，避免 hits 数量与 total 矛盾。</p>
     */
    private void applyClassificationFilter(SearchResponse response) {
        if (classificationFilter == null || response == null || response.getHits() == null) {
            return;
        }
        List<SearchHitVO> filtered = classificationFilter.filter(response.getHits());
        if (filtered != response.getHits()) {
            response.setHits(filtered);
            response.setTotal(filtered.size());
        }
    }

    /**
     * v1.2: 同时传 knowledgeBaseCodes 和 knowledgeBaseIds 时，codes 优先。
     * codes 通过 kbCode 查库转为 ID 列表后直接覆盖 knowledgeBaseIds。
     */
    private void resolveKnowledgeBaseIds(SearchRequest request) {
        List<String> codes = request.getKnowledgeBaseCodes();
        if (codes != null && !codes.isEmpty()) {
            List<Long> ids = knowledgeBaseRepository.findIdsByCodes(codes);
            if (ids.isEmpty()) {
                LOGGER.warn("【检索】knowledgeBaseCodes 未匹配到任何知识库 | codes={}", codes);
            }
            request.setKnowledgeBaseIds(ids);
        }
    }

    /**
     * 融合策略默认注入：请求未显式指定且只检索单个知识库时，读取 KB 配置 fusionStrategy。
     * 多知识库或请求已指定时不覆盖，避免策略冲突 / 违背调用方显式意图。
     */
    private void applyDefaultFusionStrategy(SearchRequest request) {
        if (request.getFusionStrategy() != null && !request.getFusionStrategy().isBlank()) {
            return;
        }
        List<Long> kbIds = request.getKnowledgeBaseIds();
        if (kbIds == null || kbIds.size() != 1) {
            return;
        }
        try {
            String snapshot = knowledgeBaseRepository.getConfigSnapshot(kbIds.get(0));
            if (snapshot == null || snapshot.isBlank()) {
                return;
            }
            String fs = JSONUtil.parseObj(snapshot).getStr("fusionStrategy");
            if ("rrf".equalsIgnoreCase(fs) || "weighted".equalsIgnoreCase(fs)) {
                request.setFusionStrategy(fs.toLowerCase());
            }
        } catch (Exception e) {
            LOGGER.debug("【检索】读取 KB 融合策略失败，沿用默认 | kbId={}", kbIds.get(0), e);
        }
    }

    /**
     * 知识库访问授权：把请求 kbIds 收敛到当前用户可见范围。
     *
     * <p>设计依据：RAG权限模型详细设计文档.md §6.3 / §11.2。白名单 = public + member + owned
     * − sensitive，由 {@link SearchPermissionFilterService#resolveAuthorizedKbIds} 统一计算。
     * 既堵住"指定非成员 kbId"，也堵住"不传 kbIds 走全库"。管理员不受限。</p>
     */
    private void applyAuthorizationFilter(SearchRequest request) {
        SearchPermissionFilterService.SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        // 管理员提前 return 仅在"无应用范围声明"时成立：跨系统代入声明了 kb: scope 时，
        // 即便映射为 admin 也必须走白名单收窄（N2），否则提前 return 会绕过应用范围约束。
        if (filter.isAdmin() && !permissionFilterService.hasApplicationScope()) {
            return;
        }
        List<Long> requestedIds = request.getKnowledgeBaseIds();
        List<Long> authorizedIds = permissionFilterService.resolveAuthorizedKbIds(filter, requestedIds);
        boolean wasEmpty = requestedIds == null || requestedIds.isEmpty();
        request.setKnowledgeBaseIds(authorizedIds);
        LOGGER.info("【知识库授权】检索范围已收敛 | requested={} | authorized={} | mode={}",
                wasEmpty ? "<all>" : requestedIds.size(), authorizedIds.size(), wasEmpty ? "fill-visible" : "intersect");
    }

    private void normalizeItemScope(SearchRequest request) {
        List<String> itemIds = request.getItemIds();
        if (itemIds == null || itemIds.isEmpty()) {
            return;
        }
        Set<Long> normalizedIds = new LinkedHashSet<>();
        try {
            for (String itemId : itemIds) {
                if (itemId == null || itemId.isBlank()) {
                    throw new NumberFormatException("blank itemId");
                }
                normalizedIds.add(Long.parseLong(itemId));
            }
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "itemIds must be valid knowledge item IDs");
        }
        if (normalizedIds.isEmpty()) {
            request.setItemIds(null);
            return;
        }
        List<KnowledgeItemEntity> items = knowledgeItemRepository.findByIds(new ArrayList<>(normalizedIds));
        Set<Long> allowedKbIds = request.getKnowledgeBaseIds() == null
                ? Set.of() : new LinkedHashSet<>(request.getKnowledgeBaseIds());
        if (items.size() != normalizedIds.size()
                || allowedKbIds.isEmpty()
                || items.stream().anyMatch(item -> "folder".equals(item.getKnowledgeType())
                    || !allowedKbIds.contains(item.getKbId()))) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "itemIds must reference documents in the requested knowledge bases");
        }
        request.setItemIds(items.stream().map(item -> String.valueOf(item.getId())).collect(Collectors.toList()));
    }

    private Long saveQueryLog(String queryText, String queryType,
                              List<Long> kbIds, List<SearchHitVO> hits, int latencyMs,
                              String searchMode, boolean cacheHit) {
        QueryLogEntity log = new QueryLogEntity();
        log.setTraceId(TraceIdHolder.getOrCreate());
        log.setUserId(PermissionHelper.getCurrentUserId());
        log.setQueryText(queryText);
        log.setQueryType(queryType);
        log.setSearchMode(searchMode);
        log.setCacheHit(cacheHit);
        if (kbIds != null && !kbIds.isEmpty()) {
            log.setKbId(kbIds.get(0));
        } else {
            log.setKbId(null);
        }
        if (hits != null) {
            log.setResultCount(hits.size());
            List<String> itemIds = new ArrayList<>();
            List<String> chunkIds = new ArrayList<>();
            Map<String, Integer> sourceCounts = new LinkedHashMap<>();
            Double topScore = null;
            for (SearchHitVO hit : hits) {
                if (hit.getItemId() != null) {
                    itemIds.add(hit.getItemId());
                }
                if (hit.getChunkId() != null && !hit.getChunkId().isBlank()) {
                    chunkIds.add(hit.getChunkId());
                }
                if (hit.getScore() != null && (topScore == null || hit.getScore() > topScore)) {
                    topScore = hit.getScore();
                }
                Object recallSources = hit.getMetadata() != null
                        ? hit.getMetadata().get("recall_sources") : null;
                if (recallSources instanceof List<?> sources) {
                    for (Object source : sources) {
                        if (source instanceof String s && !s.isBlank()) {
                            sourceCounts.merge(s, 1, Integer::sum);
                        }
                    }
                }
            }
            if (!itemIds.isEmpty()) {
                log.setTopResultIds(JSONUtil.toJsonStr(itemIds));
            }
            if (!chunkIds.isEmpty()) {
                log.setTopChunkIds(JSONUtil.toJsonStr(chunkIds));
            }
            log.setTopScore(topScore);
            if (!sourceCounts.isEmpty()) {
                log.setRecallSources(JSONUtil.toJsonStr(sourceCounts));
            }
        } else {
            log.setResultCount(0);
        }
        log.setZeroResult(log.getResultCount() == null || log.getResultCount() == 0);
        log.setLatencyMs(latencyMs);
        queryLogRepository.save(log);
        return log.getId();
    }

    /**
     * 从查询文本提取关键词（按空格分词，过滤停用词和短词）。
     * 用于前端高亮展示。
     */
    private static List<String> extractKeywords(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return Arrays.stream(query.strip().split("[\\s，。！？；、“”‘’（）]+"))
            .map(String::trim)
            .filter(w -> w.length() > 1)
            .distinct()
            .collect(Collectors.toList());
    }
}
