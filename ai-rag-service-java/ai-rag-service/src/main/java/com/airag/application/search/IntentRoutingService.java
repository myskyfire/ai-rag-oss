package com.airag.application.search;

import com.airag.application.chatbot.websearch.WebSearchFacade;
import com.airag.application.chatbot.websearch.WebSearchResult;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.search.service.LlmModelConfigResolver;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchIntent;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 统一意图路由编排（专家模式设计方案 §12）。
 *
 * <p>判档结果写入 {@code SearchRequest.intent}，由调用方在<b>缓存键计算之前</b>解析，
 * 使意图档位进入缓存键，防止 chat/web 结果污染 kb 缓存。</p>
 *
 * <p>关键约束：</p>
 * <ol>
 *   <li>默认关闭：开关关闭时一律按 kb 走原链路，不产生额外 LLM 调用；</li>
 *   <li>显式优先：调用方显式传 intent 时原样采用，不调用 LLM；</li>
 *   <li>失败保守回 kb：判档异常/未配置/非法档位一律回 kb，绝不变空结果；</li>
 *   <li>web 与 EXPERT 互斥：web 档强制清除 EXPERT queryMode（避免联网场景做知识库证据追链）。</li>
 * </ol>
 *
 * <p>web 档复用 {@link WebSearchFacade} 既有 Provider 体系，不新建联网客户端。</p>
 */
@Component
public class IntentRoutingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(IntentRoutingService.class);

    /** 意图路由总开关：默认关闭，未达 §12.4 启动门槛前仅作显式能力。 */
    @Value("${rag.search.enable-intent-routing:false}")
    private boolean enabled;

    private final PythonServiceGateway pythonServiceGateway;
    private final WebSearchFacade webSearchFacade;

    /** LLM 明文配置解析；单测未注入时沿用两参重载，保持既有 mock 契约。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LlmModelConfigResolver llmModelConfigResolver;

    public IntentRoutingService(PythonServiceGateway pythonServiceGateway,
                                WebSearchFacade webSearchFacade) {
        this.pythonServiceGateway = pythonServiceGateway;
        this.webSearchFacade = webSearchFacade;
    }

    /** 判档结果。 */
    public static class Decision {
        private final SearchIntent intent;
        private final String source;      // explicit / classified / fallback / disabled
        private final String reason;
        private final boolean applied;

        public Decision(SearchIntent intent, String source, String reason, boolean applied) {
            this.intent = intent;
            this.source = source;
            this.reason = reason;
            this.applied = applied;
        }

        public SearchIntent getIntent() { return intent; }
        public String getSource() { return source; }
        public String getReason() { return reason; }
        /** 是否由意图路由层接管（false=完全走原链路）。 */
        public boolean isApplied() { return applied; }
    }

    /**
     * 判定并回写意图档位。必须在缓存键计算之前调用。
     *
     * <p>开关关闭：返回 applied=false 的 KB 决策，request.intent 保持不变（通常为 null），
     * 缓存键与既有行为完全一致。</p>
     */
    public Decision resolve(com.airag.domain.search.dto.SearchRequest request) {
        String query = request.getQuery();
        SearchIntent explicit = SearchIntent.parse(request.getIntent());

        // 1. 显式指定优先：不调用 LLM
        if (explicit != null) {
            Decision d = apply(request, explicit, "explicit", "explicit");
            LOGGER.info("【意图路由】显式档位 | trace={} | intent={} | query={}",
                TraceIdHolder.getOrCreate(), explicit.value(), abbr(query));
            return d;
        }

        // 2. 开关关闭：保持原链路，不写 request.intent
        if (!enabled) {
            return new Decision(SearchIntent.KB, "disabled", "intent_routing_disabled", false);
        }

        // 3. LLM 三分类；失败保守回 kb
        try {
            PythonServiceGateway.IntentRouteResult result = llmModelConfigResolver == null
                ? pythonServiceGateway.routeIntent(query, null)
                : pythonServiceGateway.routeIntent(query, null,
                    llmModelConfigResolver.resolve(request.getKnowledgeBaseIds()));
            SearchIntent intent = result.getIntent() == null ? SearchIntent.KB : result.getIntent();
            String source = result.isClassified() ? "classified" : "fallback";
            Decision d = apply(request, intent, source, result.getReason());
            LOGGER.info("【意图路由】判定完成 | trace={} | intent={} | source={} | query={}",
                TraceIdHolder.getOrCreate(), intent.value(), source, abbr(query));
            return d;
        } catch (RuntimeException e) {
            LOGGER.warn("【意图路由】判定失败，保守回 kb | trace={} | query={} | reason={}",
                TraceIdHolder.getOrCreate(), abbr(query), e.getMessage());
            // 失败不写 request.intent，走原链路（与开关关闭等价），避免污染缓存键
            return new Decision(SearchIntent.KB, "fallback", "classification_failed", false);
        }
    }

    /** 应用档位到请求：写回 intent 并处理 web/EXPERT 互斥。 */
    private Decision apply(com.airag.domain.search.dto.SearchRequest request,
                           SearchIntent intent, String source, String reason) {
        request.setIntent(intent.value());
        String finalReason = reason;
        if (intent.useWeb() && "EXPERT".equalsIgnoreCase(request.getQueryMode())) {
            request.setQueryMode("AUTO");
            finalReason = "web_expert_mutual_exclusion";
            LOGGER.info("【意图路由】web 与 EXPERT 互斥，降级 queryMode=AUTO | trace={}",
                TraceIdHolder.getOrCreate());
        }
        return new Decision(intent, source, finalReason, true);
    }

    /**
     * 执行 web 档联网检索，把结构化结果转成可注入 Prompt 的命中。
     *
     * <p>未配置联网或检索失败时返回空列表；调用方应据此回退到 kb 档，
     * 不让联网失败变成空答案。</p>
     */
    public List<SearchHitVO> searchWeb(String query) {
        if (query == null || query.isBlank()) {
            return Collections.emptyList();
        }
        String uid = "";
        try {
            Long userId = PermissionHelper.getCurrentUserId();
            uid = userId == null ? "" : String.valueOf(userId);
        } catch (RuntimeException ignore) {
            // 无安全上下文（如单测）时以空 userId 走 facade 默认配置，不影响主链路
        }
        List<WebSearchResult> results = webSearchFacade.searchStructured(uid, query);
        if (results == null || results.isEmpty()) {
            LOGGER.warn("【意图路由】web 档无可用联网结果，建议回退 kb | trace={} | query={}",
                TraceIdHolder.getOrCreate(), abbr(query));
            return Collections.emptyList();
        }
        List<SearchHitVO> hits = new ArrayList<>(results.size());
        int rank = 0;
        for (WebSearchResult r : results) {
            rank++;
            // itemId 用非数字前缀，ACL/状态过滤器按既有口径保留无法解析的命中
            SearchHitVO hit = new SearchHitVO("web:" + rank,
                r.getTitle() == null ? "联网结果 " + rank : r.getTitle(),
                r.getSnippet() == null ? "" : r.getSnippet(),
                1.0 / rank);
            hit.setSourceType("web");
            hit.setSourceUrl(r.getUrl());
            hit.setSourceRef(r.getUrl());
            hit.setChunkType("web_search");
            hits.add(hit);
        }
        LOGGER.info("【意图路由】web 档联网命中 | trace={} | hits={}",
            TraceIdHolder.getOrCreate(), hits.size());
        return hits;
    }

    /** 把判档结果回显到响应，便于 A/B 与线上定位（类似 queryRoute）。 */
    public void echo(com.airag.domain.search.vo.SearchResponse response, Decision decision) {
        if (response == null || decision == null || !decision.isApplied()) {
            return;
        }
        response.setIntent(decision.getIntent().value());
        response.setIntentSource(decision.getSource());
        String reason = decision.getReason();
        response.setRouteReason(response.getRouteReason() == null || response.getRouteReason().isBlank()
            ? ("intent:" + decision.getSource() + "|" + reason)
            : response.getRouteReason() + "|intent:" + decision.getSource() + "|" + reason);
    }

    private static String abbr(String query) {
        if (query == null) {
            return "";
        }
        return query.length() > 60 ? query.substring(0, 60) : query;
    }
}
