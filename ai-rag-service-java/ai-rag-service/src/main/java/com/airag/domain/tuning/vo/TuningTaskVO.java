package com.airag.domain.tuning.vo;

import java.time.LocalDateTime;

/**
 * 参数微调任务 VO。
 */
public class TuningTaskVO {

    private Long id;
    private String taskCode;
    private Long datasetId;
    private Long kbId;
    private String searchSpace;
    private Integer nTrials;
    private String taskStatus;
    /** 最优参数组合 JSON */
    private String bestParams;
    private Double bestScore;
    private Integer completedTrials;
    /** 全部试验结果 JSON（详情查询时返回） */
    private String trialResults;
    private String errorMessage;
    private LocalDateTime createdAt;
    private LocalDateTime finishedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSearchSpace() { return searchSpace; }
    public void setSearchSpace(String searchSpace) { this.searchSpace = searchSpace; }
    public Integer getNTrials() { return nTrials; }
    public void setNTrials(Integer nTrials) { this.nTrials = nTrials; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public String getBestParams() { return bestParams; }
    public void setBestParams(String bestParams) { this.bestParams = bestParams; }
    public Double getBestScore() { return bestScore; }
    public void setBestScore(Double bestScore) { this.bestScore = bestScore; }
    public Integer getCompletedTrials() { return completedTrials; }
    public void setCompletedTrials(Integer completedTrials) { this.completedTrials = completedTrials; }
    public String getTrialResults() { return trialResults; }
    public void setTrialResults(String trialResults) { this.trialResults = trialResults; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
}
