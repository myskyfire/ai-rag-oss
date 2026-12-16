package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 查询日志实体，对应 log_query 表。
 */
@TableName("log_query")
public class QueryLogEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String traceId;
    private Long userId;
    private Long kbId;
    private String queryText;
    private String queryType;
    private Integer resultCount;
    private String topResultIds;
    private String topChunkIds;
    private String answerText;
    private String answerGroundingStatus;
    private Long promptVersionId;
    private Long answerProvenanceId;
    private String llmModel;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private java.math.BigDecimal llmCost;
    private Integer latencyMs;
    private Double topScore;
    private String recallSources;
    private String searchMode;
    private Boolean cacheHit;
    /** G4 缓存状态五态：hit/miss/unreported/unsupported（旧 cacheHit 布尔列保留兼容） */
    private String cacheStatus;
    /** G4 本次 LLM 调用用途：answer/rewrite/summary */
    private String callPurpose;
    /** G4 提示词前缀短指纹（SHA-256 前 16 位），仅用于定位缓存键变化，不落正文 */
    private String promptPrefixFp;
    private Boolean zeroResult;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getQueryText() { return queryText; }
    public void setQueryText(String queryText) { this.queryText = queryText; }
    public String getQueryType() { return queryType; }
    public void setQueryType(String queryType) { this.queryType = queryType; }
    public Integer getResultCount() { return resultCount; }
    public void setResultCount(Integer resultCount) { this.resultCount = resultCount; }
    public String getTopResultIds() { return topResultIds; }
    public void setTopResultIds(String topResultIds) { this.topResultIds = topResultIds; }
    public String getTopChunkIds() { return topChunkIds; }
    public void setTopChunkIds(String topChunkIds) { this.topChunkIds = topChunkIds; }
    public String getAnswerText() { return answerText; }
    public void setAnswerText(String answerText) { this.answerText = answerText; }
    public String getAnswerGroundingStatus() { return answerGroundingStatus; }
    public void setAnswerGroundingStatus(String answerGroundingStatus) { this.answerGroundingStatus = answerGroundingStatus; }
    public Long getPromptVersionId() { return promptVersionId; }
    public void setPromptVersionId(Long promptVersionId) { this.promptVersionId = promptVersionId; }
    public Long getAnswerProvenanceId() { return answerProvenanceId; }
    public void setAnswerProvenanceId(Long answerProvenanceId) { this.answerProvenanceId = answerProvenanceId; }
    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }
    public Integer getPromptTokens() { return promptTokens; }
    public void setPromptTokens(Integer promptTokens) { this.promptTokens = promptTokens; }
    public Integer getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(Integer completionTokens) { this.completionTokens = completionTokens; }
    public Integer getTotalTokens() { return totalTokens; }
    public void setTotalTokens(Integer totalTokens) { this.totalTokens = totalTokens; }
    public java.math.BigDecimal getLlmCost() { return llmCost; }
    public void setLlmCost(java.math.BigDecimal llmCost) { this.llmCost = llmCost; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
    public Double getTopScore() { return topScore; }
    public void setTopScore(Double topScore) { this.topScore = topScore; }
    public String getRecallSources() { return recallSources; }
    public void setRecallSources(String recallSources) { this.recallSources = recallSources; }
    public String getSearchMode() { return searchMode; }
    public void setSearchMode(String searchMode) { this.searchMode = searchMode; }
    public Boolean getCacheHit() { return cacheHit; }
    public void setCacheHit(Boolean cacheHit) { this.cacheHit = cacheHit; }
    public String getCacheStatus() { return cacheStatus; }
    public void setCacheStatus(String cacheStatus) { this.cacheStatus = cacheStatus; }
    public String getCallPurpose() { return callPurpose; }
    public void setCallPurpose(String callPurpose) { this.callPurpose = callPurpose; }
    public String getPromptPrefixFp() { return promptPrefixFp; }
    public void setPromptPrefixFp(String promptPrefixFp) { this.promptPrefixFp = promptPrefixFp; }
    public Boolean getZeroResult() { return zeroResult; }
    public void setZeroResult(Boolean zeroResult) { this.zeroResult = zeroResult; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
