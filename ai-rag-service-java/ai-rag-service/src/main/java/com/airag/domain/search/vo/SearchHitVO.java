package com.airag.domain.search.vo;

import java.util.List;
import java.util.Map;

public class SearchHitVO {

    private String itemId;
    private String kbId;
    private String chunkId;
    private String title;
    private String itemTitle;
    private String snippet;
    private Double score;
    private String chunkType;
    private String sectionTitle;
    private String sourceType;
    private String sourceUrl;
    private String sourceRef;
    private Integer sourcePage;
    private Integer chunkNo;
    private List<String> highlights;
    private String knowledgeType;
    private Integer totalChunksInDoc;
    private Integer snippetLength;

    /** P1 新增：类型化扩展属性（从 kb_item.ext_attrs 映射的白名单字段）*/
    private Map<String, Object> typedAttributes;

    /** P1 新增：元数据（recall_sources/versionNo/等追踪信息）*/
    private Map<String, Object> metadata;

    /** P2 新增：rerank 分数*/
    private Double rerankScore;

    // ---- v1.6 知识新鲜度衰减字段 ----
    /** 新鲜度得分 [0,1]，已参与 score 乘积加权 */
    private Double freshness;
    /** 过时状态：FRESH / AGING / STALE */
    private String staleness;
    /** 人类可读的过期提示 */
    private String stalenessWarning;
    /** 过时判定阈值 [0,1]，freshness 低于此值视为过时 */
    private Double staleThreshold;
    /** 衰减函数模型：EXP / GAUSS / LOGISTIC / LINEAR / NONE */
    private String decayModel;
    /** 半衰期天数 */
    private Integer decayHalfLifeDays;
    /** 初始可信度 [0,1] */
    private Double initialConfidence;
    /** 知识对象创建时间 */
    private String createdAt;
    /** 知识已存在的天数 */
    private Long ageDays;

    /** 图片分片的预签名 URL（chunkType=image 时由 Python 返回） */
    private String imageUrl;

    /** 内嵌图片的稳定 object_key（查询时由 Java 动态签名写入 imageUrl） */
    private String imageObjectKey;

    /** 内容版本序号（多版本管理：命中的 chunk 属于哪个版本） */
    private Integer versionNo;

    /** 阶段 1：Level 0 元数据前缀（文件名 / 标题路径 / 页码），零 LLM 调用生成 */
    private String contextLabel;

    public SearchHitVO() {
    }

    public SearchHitVO(String itemId, String title, String snippet, Double score) {
        this.itemId = itemId;
        this.title = title;
        this.snippet = snippet;
        this.score = score;
        this.snippetLength = snippet != null ? snippet.length() : 0;
    }

    public String getItemId() {
        return itemId;
    }

    public void setItemId(String itemId) {
        this.itemId = itemId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }

    public String getSnippet() {
        return snippet;
    }

    public void setSnippet(String snippet) {
        this.snippet = snippet;
    }

    public Double getScore() {
        return score;
    }

    public void setScore(Double score) {
        this.score = score;
    }

    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }
    public String getChunkId() { return chunkId; }
    public void setChunkId(String chunkId) { this.chunkId = chunkId; }
    public String getChunkType() { return chunkType; }
    public void setChunkType(String chunkType) { this.chunkType = chunkType; }
    public String getSectionTitle() { return sectionTitle; }
    public void setSectionTitle(String sectionTitle) { this.sectionTitle = sectionTitle; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public Integer getSourcePage() { return sourcePage; }
    public void setSourcePage(Integer sourcePage) { this.sourcePage = sourcePage; }
    public Integer getChunkNo() { return chunkNo; }
    public void setChunkNo(Integer chunkNo) { this.chunkNo = chunkNo; }
    public List<String> getHighlights() { return highlights; }
    public void setHighlights(List<String> highlights) { this.highlights = highlights; }
    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }
    public Integer getTotalChunksInDoc() { return totalChunksInDoc; }
    public void setTotalChunksInDoc(Integer totalChunksInDoc) { this.totalChunksInDoc = totalChunksInDoc; }
    public Integer getSnippetLength() { return snippetLength; }
    public void setSnippetLength(Integer snippetLength) { this.snippetLength = snippetLength; }

    public Map<String, Object> getTypedAttributes() { return typedAttributes; }
    public void setTypedAttributes(Map<String, Object> typedAttributes) { this.typedAttributes = typedAttributes; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public Double getRerankScore() { return rerankScore; }
    public void setRerankScore(Double rerankScore) { this.rerankScore = rerankScore; }

    public Double getFreshness() { return freshness; }
    public void setFreshness(Double freshness) { this.freshness = freshness; }

    public String getStaleness() { return staleness; }
    public void setStaleness(String staleness) { this.staleness = staleness; }

    public String getStalenessWarning() { return stalenessWarning; }
    public void setStalenessWarning(String stalenessWarning) { this.stalenessWarning = stalenessWarning; }

    public Double getStaleThreshold() { return staleThreshold; }
    public void setStaleThreshold(Double staleThreshold) { this.staleThreshold = staleThreshold; }

    public String getDecayModel() { return decayModel; }
    public void setDecayModel(String decayModel) { this.decayModel = decayModel; }

    public Integer getDecayHalfLifeDays() { return decayHalfLifeDays; }
    public void setDecayHalfLifeDays(Integer decayHalfLifeDays) { this.decayHalfLifeDays = decayHalfLifeDays; }

    public Double getInitialConfidence() { return initialConfidence; }
    public void setInitialConfidence(Double initialConfidence) { this.initialConfidence = initialConfidence; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public Long getAgeDays() { return ageDays; }
    public void setAgeDays(Long ageDays) { this.ageDays = ageDays; }

    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public String getImageObjectKey() { return imageObjectKey; }
    public void setImageObjectKey(String imageObjectKey) { this.imageObjectKey = imageObjectKey; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }

    public String getContextLabel() { return contextLabel; }
    public void setContextLabel(String contextLabel) { this.contextLabel = contextLabel; }

    /** 浅拷贝：上下文装配裁剪 snippet 时保留原始检索证据对象不被修改。 */
    public SearchHitVO copy() {
        SearchHitVO c = new SearchHitVO();
        c.itemId = this.itemId;
        c.kbId = this.kbId;
        c.chunkId = this.chunkId;
        c.title = this.title;
        c.itemTitle = this.itemTitle;
        c.snippet = this.snippet;
        c.score = this.score;
        c.chunkType = this.chunkType;
        c.sectionTitle = this.sectionTitle;
        c.sourceType = this.sourceType;
        c.sourceUrl = this.sourceUrl;
        c.sourceRef = this.sourceRef;
        c.sourcePage = this.sourcePage;
        c.chunkNo = this.chunkNo;
        c.highlights = this.highlights;
        c.knowledgeType = this.knowledgeType;
        c.totalChunksInDoc = this.totalChunksInDoc;
        c.snippetLength = this.snippetLength;
        c.typedAttributes = this.typedAttributes;
        c.metadata = this.metadata;
        c.rerankScore = this.rerankScore;
        c.freshness = this.freshness;
        c.staleness = this.staleness;
        c.stalenessWarning = this.stalenessWarning;
        c.staleThreshold = this.staleThreshold;
        c.decayModel = this.decayModel;
        c.decayHalfLifeDays = this.decayHalfLifeDays;
        c.initialConfidence = this.initialConfidence;
        c.createdAt = this.createdAt;
        c.ageDays = this.ageDays;
        c.imageUrl = this.imageUrl;
        c.imageObjectKey = this.imageObjectKey;
        c.versionNo = this.versionNo;
        c.contextLabel = this.contextLabel;
        return c;
    }
}
