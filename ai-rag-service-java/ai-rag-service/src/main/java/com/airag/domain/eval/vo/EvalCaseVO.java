package com.airag.domain.eval.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评测用例视图。
 */
public class EvalCaseVO {

    private Long id;
    private Long datasetId;
    private String question;
    private String expectedAnswer;
    private String expectedDocIds;
    private String expectedChunkIds;
    private String evalMode;
    private String anchorJson;
    private String caseKey;
    private Long sourceQueryLogId;
    private String difficulty;
    private Integer sortOrder;
    private List<EvalCaseLabelVO> labels;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getExpectedAnswer() { return expectedAnswer; }
    public void setExpectedAnswer(String expectedAnswer) { this.expectedAnswer = expectedAnswer; }
    public String getExpectedDocIds() { return expectedDocIds; }
    public void setExpectedDocIds(String expectedDocIds) { this.expectedDocIds = expectedDocIds; }
    public String getExpectedChunkIds() { return expectedChunkIds; }
    public void setExpectedChunkIds(String expectedChunkIds) { this.expectedChunkIds = expectedChunkIds; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
    public String getAnchorJson() { return anchorJson; }
    public void setAnchorJson(String anchorJson) { this.anchorJson = anchorJson; }
    public String getCaseKey() { return caseKey; }
    public void setCaseKey(String caseKey) { this.caseKey = caseKey; }
    public Long getSourceQueryLogId() { return sourceQueryLogId; }
    public void setSourceQueryLogId(Long sourceQueryLogId) { this.sourceQueryLogId = sourceQueryLogId; }
    public String getDifficulty() { return difficulty; }
    public void setDifficulty(String difficulty) { this.difficulty = difficulty; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public List<EvalCaseLabelVO> getLabels() { return labels; }
    public void setLabels(List<EvalCaseLabelVO> labels) { this.labels = labels; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
