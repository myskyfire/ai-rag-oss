package com.airag.domain.search.vo;

import java.util.List;

public class SearchResponse {

    private String query;
    private Integer total;
    private List<SearchHitVO> hits;
    /** 本次查询日志 ID，前端提交反馈时需回传 */
    private Long queryLogId;

    /** 阶段 1：实际命中的查询档位 L0 / L1 / L2 */
    private String queryRoute;

    /** 阶段 1：路由判据，便于评测与线上问题定位 */
    private String routeReason;

    /** §12 统一意图档位回显：chat / kb / web（未启用意图路由时为 null）。 */
    private String intent;

    /** §12 意图判定来源：explicit（调用方显式）/ classified（LLM 判定）/ fallback（保守回退）。 */
    private String intentSource;

    public SearchResponse() {
    }

    public SearchResponse(String query, Integer total, List<SearchHitVO> hits) {
        this.query = query;
        this.total = total;
        this.hits = hits;
    }

    public String getQuery() {
        return query;
    }

    public void setQuery(String query) {
        this.query = query;
    }

    public Integer getTotal() {
        return total;
    }

    public void setTotal(Integer total) {
        this.total = total;
    }

    public List<SearchHitVO> getHits() {
        return hits;
    }

    public void setHits(List<SearchHitVO> hits) {
        this.hits = hits;
    }

    public Long getQueryLogId() { return queryLogId; }
    public void setQueryLogId(Long queryLogId) { this.queryLogId = queryLogId; }

    public String getQueryRoute() { return queryRoute; }
    public void setQueryRoute(String queryRoute) { this.queryRoute = queryRoute; }

    public String getRouteReason() { return routeReason; }
    public void setRouteReason(String routeReason) { this.routeReason = routeReason; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public String getIntentSource() { return intentSource; }
    public void setIntentSource(String intentSource) { this.intentSource = intentSource; }
}
