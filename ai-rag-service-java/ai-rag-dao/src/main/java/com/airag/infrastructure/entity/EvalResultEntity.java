package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测结果实体，对应 kb_eval_result 表。
 */
@TableName("kb_eval_result")
public class EvalResultEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long taskId;
    private Long caseId;
    /** rank 是 MySQL 8.0 保留字，裸写会被 MyBatis-Plus 拼进 SQL 导致 1064，必须反引号转义。 */
    @TableField("`rank`")
    private Integer rank;
    private Double score;
    private String recallAtK;
    private Double mrr;
    private String ndcgAtK;
    private String recalledDocIds;
    private String recalledChunkIds;
    private Integer latencyMs;
    private String errorMessage;
    private String answerText;
    private String citations;
    private Integer tokenCount;
    private Double cost;
    private String failureType;
    private String answerMetricsJson;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public Integer getRank() { return rank; }
    public void setRank(Integer rank) { this.rank = rank; }
    public Double getScore() { return score; }
    public void setScore(Double score) { this.score = score; }
    public String getRecallAtK() { return recallAtK; }
    public void setRecallAtK(String recallAtK) { this.recallAtK = recallAtK; }
    public Double getMrr() { return mrr; }
    public void setMrr(Double mrr) { this.mrr = mrr; }
    public String getNdcgAtK() { return ndcgAtK; }
    public void setNdcgAtK(String ndcgAtK) { this.ndcgAtK = ndcgAtK; }
    public String getRecalledDocIds() { return recalledDocIds; }
    public void setRecalledDocIds(String recalledDocIds) { this.recalledDocIds = recalledDocIds; }
    public String getRecalledChunkIds() { return recalledChunkIds; }
    public void setRecalledChunkIds(String recalledChunkIds) { this.recalledChunkIds = recalledChunkIds; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getAnswerText() { return answerText; }
    public void setAnswerText(String answerText) { this.answerText = answerText; }
    public String getCitations() { return citations; }
    public void setCitations(String citations) { this.citations = citations; }
    public Integer getTokenCount() { return tokenCount; }
    public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }
    public Double getCost() { return cost; }
    public void setCost(Double cost) { this.cost = cost; }
    public String getFailureType() { return failureType; }
    public void setFailureType(String failureType) { this.failureType = failureType; }
    public String getAnswerMetricsJson() { return answerMetricsJson; }
    public void setAnswerMetricsJson(String answerMetricsJson) { this.answerMetricsJson = answerMetricsJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
