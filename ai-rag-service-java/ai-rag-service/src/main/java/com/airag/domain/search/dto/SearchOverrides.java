package com.airag.domain.search.dto;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;

/**
 * 检索参数覆盖配置，作为 ASK 接口的可选嵌套对象。
 *
 * <p>仅非 null 字段会覆盖 {@link SearchRequest} 的默认值，
 * null 字段保持 SearchDomainService 的默认行为不变。</p>
 *
 * <p>调用方可以传入部分参数做微调，无需了解所有默认值。</p>
 */
public class SearchOverrides {

    /** 召回模式: vector / keyword / title_tag / hybrid */
    private String searchMode;

    /** 是否启用 rerank */
    private Boolean needRerank;

    /** 向量召回 TopK */
    private Integer vectorTopK;

    /** BM25 召回 TopK */
    private Integer bm25TopK;

    /** 标题召回 TopK */
    private Integer titleTopK;

    /** 向量融合权重 [0,1] */
    private Double vectorWeight;

    /** BM25 融合权重 [0,1] */
    private Double bm25Weight;

    /** 标题融合权重 [0,1] */
    private Double titleWeight;

    /** 实体锚定融合权重 [0,1] */
    private Double entityWeight;

    /** 实体锚定召回 TopK */
    private Integer entityTopK;

    /** 标签检索融合权重 [0,1] */
    private Double tagWeight;

    /** 标签检索召回 TopK */
    private Integer tagTopK;

    /** rerank 后保留数量 */
    private Integer rerankTopN;

    /** 检索得分阈值 [0,1] */
    private Double scoreThreshold;

    /** 检索意图预设: precise / overview / troubleshoot / quick_fact / balanced */
    private String searchIntent;

    /** 新鲜度预设: realtime / recent / standard / longterm / permanent */
    private String freshnessPreset;

    /** 分块上下文窗口大小 */
    private Integer contextWindow;

    /** 过滤条件（白名单字段 + extAttrs 扩展映射） */
    private Map<String, Object> filters;

    /** 排除/否定过滤条件 */
    private Map<String, Object> exclude;

    /** 排序策略 */
    private List<SearchRequest.SortByItem> sortBy;

    /** 查询分档：AUTO / L0 / L1 / L2 / EXPERT（L3 专家模式，默认关，供 ASK 调用方显式选路） */
    private String queryMode;

    /** §12 统一意图档位：chat / kb / web，显式指定优先于自动判定。 */
    private String intent;

    /**
     * 声明式关系扩展（高级，默认关闭）。非 null 时透传到检索请求；
     * 仅 enabled=true 且提供 sourceNamespace + anchorEntityIds 时生效，失败降级保留基线结果。
     */
    @Valid
    private SearchRequest.RelationshipExpansion relationshipExpansion;

    // ---- getters & setters ----

    public String getSearchMode() { return searchMode; }
    public void setSearchMode(String searchMode) { this.searchMode = searchMode; }

    public Boolean getNeedRerank() { return needRerank; }
    public void setNeedRerank(Boolean needRerank) { this.needRerank = needRerank; }

    public Integer getVectorTopK() { return vectorTopK; }
    public void setVectorTopK(Integer vectorTopK) { this.vectorTopK = vectorTopK; }

    public Integer getBm25TopK() { return bm25TopK; }
    public void setBm25TopK(Integer bm25TopK) { this.bm25TopK = bm25TopK; }

    public Integer getTitleTopK() { return titleTopK; }
    public void setTitleTopK(Integer titleTopK) { this.titleTopK = titleTopK; }

    public Double getVectorWeight() { return vectorWeight; }
    public void setVectorWeight(Double vectorWeight) { this.vectorWeight = vectorWeight; }

    public Double getBm25Weight() { return bm25Weight; }
    public void setBm25Weight(Double bm25Weight) { this.bm25Weight = bm25Weight; }

    public Double getTitleWeight() { return titleWeight; }
    public void setTitleWeight(Double titleWeight) { this.titleWeight = titleWeight; }

    public Double getEntityWeight() { return entityWeight; }
    public void setEntityWeight(Double entityWeight) { this.entityWeight = entityWeight; }

    public Integer getEntityTopK() { return entityTopK; }
    public void setEntityTopK(Integer entityTopK) { this.entityTopK = entityTopK; }

    public Double getTagWeight() { return tagWeight; }
    public void setTagWeight(Double tagWeight) { this.tagWeight = tagWeight; }

    public Integer getTagTopK() { return tagTopK; }
    public void setTagTopK(Integer tagTopK) { this.tagTopK = tagTopK; }

    public Integer getRerankTopN() { return rerankTopN; }
    public void setRerankTopN(Integer rerankTopN) { this.rerankTopN = rerankTopN; }

    public Double getScoreThreshold() { return scoreThreshold; }
    public void setScoreThreshold(Double scoreThreshold) { this.scoreThreshold = scoreThreshold; }

    public String getSearchIntent() { return searchIntent; }
    public void setSearchIntent(String searchIntent) { this.searchIntent = searchIntent; }

    public String getFreshnessPreset() { return freshnessPreset; }
    public void setFreshnessPreset(String freshnessPreset) { this.freshnessPreset = freshnessPreset; }

    public Integer getContextWindow() { return contextWindow; }
    public void setContextWindow(Integer contextWindow) { this.contextWindow = contextWindow; }

    public Map<String, Object> getFilters() { return filters; }
    public void setFilters(Map<String, Object> filters) { this.filters = filters; }

    public Map<String, Object> getExclude() { return exclude; }
    public void setExclude(Map<String, Object> exclude) { this.exclude = exclude; }

    public List<SearchRequest.SortByItem> getSortBy() { return sortBy; }
    public void setSortBy(List<SearchRequest.SortByItem> sortBy) { this.sortBy = sortBy; }

    public String getQueryMode() { return queryMode; }
    public void setQueryMode(String queryMode) { this.queryMode = queryMode; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public SearchRequest.RelationshipExpansion getRelationshipExpansion() { return relationshipExpansion; }
    public void setRelationshipExpansion(SearchRequest.RelationshipExpansion relationshipExpansion) { this.relationshipExpansion = relationshipExpansion; }
}
