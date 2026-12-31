package com.airag.domain.search.dto;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 搜索请求参数。
 * searchMode: vector / keyword / title_tag / hybrid (default)
 * 
 * P1 功能扩展：
 * - filters: 平台白名单过滤字段 + extAttrs 扩展映射
 * - sortBy: 受控排序策略（白名单字段）
 * - returnFields: 结果字段裁剪控制
 * - resultView: snippet / structured 结果视图
 */
public class SearchRequest {

    @NotNull(message = "query must not be null")
    @Size(min = 1, max = 200, message = "query length must be between 1 and 200")
    private String query;

    private List<Long> knowledgeBaseIds;

    /**
     * 可选知识对象范围。传入后仅从指定文档的已索引分块中召回；未传或空列表时保持全知识库检索。
     * 使用 String 避免浏览器对 Snowflake ID 的精度丢失。
     */
    @Size(max = 100, message = "itemIds count must not exceed 100")
    private List<String> itemIds;

    /**
     * v1.2 新增：知识库编码列表。同时传时优先于 knowledgeBaseIds，
     * 后端自动按 kbCode 查库转为 ID 列表。
     * 调用方只需要维护 {系统A→sys_a_kb} 的字符串映射，无需关心 Snowflake ID。
     */
    private List<String> knowledgeBaseCodes;

    @NotNull(message = "limit must not be null")
    @Min(value = 1, message = "limit must be greater than or equal to 1")
    @Max(value = 100, message = "limit must be less than or equal to 100")
    private Integer limit;

    /** 召回模式: vector / keyword / title_tag / hybrid。默认 hybrid。*/
    private String searchMode;

    /** 是否启用 rerank，默认 true。*/
    private Boolean needRerank;

    /** 是否启用 HyDE 假设文档嵌入；不传时跟随全局开关 rag.search.enable-hyde（默认关闭）。*/
    private Boolean enableHyde;

    /** 向量召回 TopK（覆盖知识库配置） */
    private Integer vectorTopK;

    /** BM25 召回 TopK（覆盖知识库配置） */
    private Integer bm25TopK;

    /** 标题召回 TopK（覆盖知识库配置） */
    private Integer titleTopK;

    /** 向量融合权重 [0,1]（覆盖知识库配置） */
    private Double vectorWeight;

    /** BM25 融合权重 [0,1]（覆盖知识库配置） */
    private Double bm25Weight;

    /** 标题融合权重 [0,1]（覆盖知识库配置） */
    private Double titleWeight;

    /** 实体锚定融合权重 [0,1]（覆盖知识库配置） */
    private Double entityWeight;

    /** 实体锚定召回 TopK（覆盖知识库配置） */
    private Integer entityTopK;

    /** 标签检索融合权重 [0,1]（覆盖知识库配置） */
    private Double tagWeight;

    /** 标签检索召回 TopK（覆盖知识库配置） */
    private Integer tagTopK;

    /** rerank 后保留数量（覆盖知识库配置） */
    private Integer rerankTopN;

    /** 检索得分阈值 [0,1]（覆盖知识库配置） */
    private Double scoreThreshold;

    /** P1 新增：过滤条件（白名单字段 + extAttrs 扩展映射）*/
    private Map<String, Object> filters;

    /** v1.3 新增：排除/否定过滤条件（白名单字段 + extAttrs 扩展映射），与 filters 为 AND 逻辑，exclude 内部多个条件为 AND 逻辑 */
    private Map<String, Object> exclude;

    /** P2 新增：排序策略（白名单排序键）*/
    private List<SortByItem> sortBy;

    /** P1 新增：返回字段裁剪控制*/
    private List<String> returnFields;

    /** P1 新增：结果视图 snippet/structured，默认 snippet*/
    private String resultView;

    /**
     * v1.6 新增：新鲜度预设模式，提供语义化的时效性配置。
     *
     * <p>预设值及其参数映射：</p>
     * <ul>
     *   <li><b>realtime</b> — 实时知识（EXP, 7天半衰期, minFreshness=0.5）</li>
     *   <li><b>recent</b>   — 近期知识（EXP, 90天半衰期, minFreshness=0.3）</li>
     *   <li><b>standard</b> — 标准知识（EXP, 365天半衰期, minFreshness=0.0，默认）</li>
     *   <li><b>longterm</b> — 长期知识（LINEAR, 730天半衰期, minFreshness=0.0）</li>
     *   <li><b>permanent</b>— 永久知识（NONE, 无衰减, minFreshness=0.0）</li>
     * </ul>
     *
     * <p>优先级：显式参数 &gt; freshnessPreset &gt; item ext_attrs &gt; 全局默认值。
     * 仅当对应显式参数（decayModel/minFreshness 等）未设置时，预设才生效。</p>
     */
    private String freshnessPreset;

    /** v1.6 新增：最小新鲜度阈值 [0,1]，过滤掉低于此值的过时知识 */
    private Double minFreshness;

    /**
     * v1.29 新增（能力 3）：是否召回已归档条目，默认 false。
     *
     * <p>归档策略把「新鲜度低于阈值的条目」移出默认检索范围。用户排查历史问题时
     * 需要能显式找回，因此提供这个开关。</p>
     *
     * <p><b>注意</b>：传 true 也<b>不会</b>召回 {@code pending_purge} 的条目——
     * 那些已过保留期并在等待物理清理，返回给用户只会让「已清理」的承诺落空。</p>
     *
     * <p>该参数是否真正生效还取决于 {@code rag.search.filter-lifecycle-state} 开关：
     * 开关关闭时整道过滤不存在，本参数不产生任何效果。</p>
     */
    private Boolean includeArchived;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public List<Long> getKnowledgeBaseIds() { return knowledgeBaseIds; }
    public void setKnowledgeBaseIds(List<Long> knowledgeBaseIds) { this.knowledgeBaseIds = knowledgeBaseIds; }

    public List<String> getItemIds() { return itemIds; }
    public void setItemIds(List<String> itemIds) { this.itemIds = itemIds; }

    public List<String> getKnowledgeBaseCodes() { return knowledgeBaseCodes; }
    public void setKnowledgeBaseCodes(List<String> knowledgeBaseCodes) { this.knowledgeBaseCodes = knowledgeBaseCodes; }

    public Integer getLimit() { return limit; }
    public void setLimit(Integer limit) { this.limit = limit; }

    public String getSearchMode() { return searchMode; }
    public void setSearchMode(String searchMode) { this.searchMode = searchMode; }

    public Boolean getNeedRerank() { return needRerank; }
    public void setNeedRerank(Boolean needRerank) { this.needRerank = needRerank; }

    public Boolean getEnableHyde() { return enableHyde; }
    public void setEnableHyde(Boolean enableHyde) { this.enableHyde = enableHyde; }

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

    public Map<String, Object> getFilters() { return filters; }
    public void setFilters(Map<String, Object> filters) { this.filters = filters; }

    public Map<String, Object> getExclude() { return exclude; }
    public void setExclude(Map<String, Object> exclude) { this.exclude = exclude; }

    public List<SortByItem> getSortBy() { return sortBy; }
    public void setSortBy(List<SortByItem> sortBy) { this.sortBy = sortBy; }

    public List<String> getReturnFields() { return returnFields; }
    public void setReturnFields(List<String> returnFields) { this.returnFields = returnFields; }

    public String getResultView() { return resultView; }
    public void setResultView(String resultView) { this.resultView = resultView; }

    public String getFreshnessPreset() { return freshnessPreset; }
    public void setFreshnessPreset(String freshnessPreset) { this.freshnessPreset = freshnessPreset; }

    public Double getMinFreshness() { return minFreshness; }
    public void setMinFreshness(Double minFreshness) { this.minFreshness = minFreshness; }

    public Boolean getIncludeArchived() { return includeArchived; }
    public void setIncludeArchived(Boolean includeArchived) { this.includeArchived = includeArchived; }

    /**
     * v1.7 新增：检索意图预设，将自然语言意图映射为检索参数组合。
     *
     * <p>预设值及其参数映射：</p>
     * <ul>
     *   <li><b>precise</b>       — 精确检索（hybrid, rerank, 向量权重 0.60）</li>
     *   <li><b>overview</b>      — 全貌浏览（hybrid, no-rerank, 标题权重 0.30, topK=30）</li>
     *   <li><b>troubleshoot</b>  — 故障排查（keyword, rerank, BM25 权重 0.60）</li>
     *   <li><b>quick_fact</b>    — 快速事实（vector, no-rerank, 向量权重 0.80, topK=3）</li>
     *   <li><b>balanced</b>      — 平衡检索（hybrid, rerank, 默认权重，默认）</li>
     * </ul>
     *
     * <p>优先级：显式参数 &gt; searchIntent &gt; 默认值。
     * 仅当对应显式参数（searchMode/vectorWeight 等）未设置时，预设才生效。</p>
     */
    private String searchIntent;

    /** v1.7 新增：分块上下文窗口大小，返回匹配分块前后各 N 个相邻分块内容，默认 0（仅匹配分块） */
    private Integer contextWindow;

    /** 可选声明式关系扩展；缺失或 enabled=false 时严格保持既有检索链路。 */
    @Valid
    private RelationshipExpansion relationshipExpansion;

    /**
     * 查询分档：AUTO（默认）/ L0 / L1 / L2 / EXPERT（L3 专家模式）。
     *
     * <p>显式档位用于 A/B 评测与问题定位；不传时由查询文本规则自动路由。
     * EXPERT 只认显式 opt-in，不进 AUTO 路由，且受 rag.search.expert.enabled 开关控制（默认关），
     * 关闭时退化为 L2/L0 基线。</p>
     */
    private String queryMode;

    /**
     * 统一意图档位（§12）：chat / kb / web。
     *
     * <p>显式指定优先于自动判定，且不消耗一次 LLM 判定调用；不传时由意图路由层
     * （默认关闭）判定，关闭或未指定一律按 kb 走原有知识库链路。</p>
     *
     * <p>与 {@link #queryMode} 正交：intent 选「去哪检索」，queryMode 选「kb 内追多深」。
     * web 档与 EXPERT(L3) 互斥。</p>
     */
    private String intent;

    /**
     * 多路融合策略（可选，默认 weighted）：weighted=归一化加权融合（现行默认）；
     * rrf=Reciprocal Rank Fusion（只看排名、免疫跨路分数尺度差异）。
     * 不传时严格保持默认加权融合行为。
     */
    private String fusionStrategy;

    public String getSearchIntent() { return searchIntent; }
    public void setSearchIntent(String searchIntent) { this.searchIntent = searchIntent; }

    public Integer getContextWindow() { return contextWindow; }
    public void setContextWindow(Integer contextWindow) { this.contextWindow = contextWindow; }

    public RelationshipExpansion getRelationshipExpansion() { return relationshipExpansion; }
    public void setRelationshipExpansion(RelationshipExpansion relationshipExpansion) { this.relationshipExpansion = relationshipExpansion; }

    public String getQueryMode() { return queryMode; }
    public void setQueryMode(String queryMode) { this.queryMode = queryMode; }

    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }

    public String getFusionStrategy() { return fusionStrategy; }
    public void setFusionStrategy(String fusionStrategy) { this.fusionStrategy = fusionStrategy; }

    /**
     * Relationship-enhanced retrieval parameters. This object is deliberately nullable so
     * old requests produce no Python graph request and the exact pre-existing response.
     */
    public static class RelationshipExpansion {
        private Boolean enabled;

        @Size(max = 64, message = "relationship sourceNamespace length must not exceed 64")
        private String sourceNamespace;

        @Size(max = 20, message = "relationship anchorEntityIds count must not exceed 20")
        private List<@Size(min = 1, max = 128, message = "relationship anchor entity id length must be between 1 and 128") String> anchorEntityIds;

        @Min(value = 1, message = "relationship maxHops must be at least 1")
        @Max(value = 2, message = "relationship maxHops must not exceed 2")
        private Integer maxHops;

        @Min(value = 1, message = "relationship neighborLimit must be at least 1")
        @Max(value = 200, message = "relationship neighborLimit must not exceed 200")
        private Integer neighborLimit;

        @Min(value = 1, message = "relationship chunkLimit must be at least 1")
        @Max(value = 200, message = "relationship chunkLimit must not exceed 200")
        private Integer chunkLimit;

        @Size(max = 100, message = "relationship allowedRelations count must not exceed 100")
        private List<@Size(min = 1, max = 64, message = "relationship relation length must be between 1 and 64") String> allowedRelations;

        public Boolean getEnabled() { return enabled; }
        public void setEnabled(Boolean enabled) { this.enabled = enabled; }
        public String getSourceNamespace() { return sourceNamespace; }
        public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
        public List<String> getAnchorEntityIds() { return anchorEntityIds; }
        public void setAnchorEntityIds(List<String> anchorEntityIds) { this.anchorEntityIds = anchorEntityIds; }
        public Integer getMaxHops() { return maxHops; }
        public void setMaxHops(Integer maxHops) { this.maxHops = maxHops; }
        public Integer getNeighborLimit() { return neighborLimit; }
        public void setNeighborLimit(Integer neighborLimit) { this.neighborLimit = neighborLimit; }
        public Integer getChunkLimit() { return chunkLimit; }
        public void setChunkLimit(Integer chunkLimit) { this.chunkLimit = chunkLimit; }
        public List<String> getAllowedRelations() { return allowedRelations; }
        public void setAllowedRelations(List<String> allowedRelations) { this.allowedRelations = allowedRelations; }

        /**
         * 服务层统一参数校验（覆盖 HTTP、ASK、MCP 等非 MVC 校验入口）。
         * 仅 enabled=true 时要求 sourceNamespace 与 anchorEntityIds 必填并限制范围；
         * 未启用或不传时严格保持既有检索链路，不产生额外调用。
         */
        public void validate() {
            if (!Boolean.TRUE.equals(enabled)) {
                return;
            }
            if (sourceNamespace == null || sourceNamespace.isBlank()) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.sourceNamespace 启用时必填");
            }
            if (sourceNamespace.length() > 64) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.sourceNamespace 长度不能超过 64");
            }
            if (anchorEntityIds == null || anchorEntityIds.isEmpty()) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.anchorEntityIds 启用时至少提供一个锚点实体 ID");
            }
            if (anchorEntityIds.size() > 20) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.anchorEntityIds 最多 20 个");
            }
            for (String id : anchorEntityIds) {
                if (id == null || id.isBlank() || id.length() > 128) {
                    throw new BizException(ErrorCodes.BAD_REQUEST,
                            "relationshipExpansion.anchorEntityIds 每个元素长度须为 1~128");
                }
            }
            if (maxHops != null && (maxHops < 1 || maxHops > 2)) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.maxHops 须在 1~2 之间");
            }
            if (neighborLimit != null && (neighborLimit < 1 || neighborLimit > 200)) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.neighborLimit 须在 1~200 之间");
            }
            if (chunkLimit != null && (chunkLimit < 1 || chunkLimit > 200)) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "relationshipExpansion.chunkLimit 须在 1~200 之间");
            }
            if (allowedRelations != null) {
                if (allowedRelations.size() > 100) {
                    throw new BizException(ErrorCodes.BAD_REQUEST,
                            "relationshipExpansion.allowedRelations 最多 100 个");
                }
                for (String relation : allowedRelations) {
                    if (relation == null || relation.isBlank() || relation.length() > 64) {
                        throw new BizException(ErrorCodes.BAD_REQUEST,
                                "relationshipExpansion.allowedRelations 每个元素长度须为 1~64");
                    }
                }
            }
        }
    }

    /**
     * 排序项：仅允许白名单字段。
     */
    public static class SortByItem {
        private String field;
        private String order; // asc / desc

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }

        public String getOrder() { return order; }
        public void setOrder(String order) { this.order = order; }
    }
}
