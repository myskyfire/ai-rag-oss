package com.airag.domain.task.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public class TaskSummaryVO {

    @JsonProperty("id")
    private Long taskId;
    private String taskType;
    private String taskStatus;
    private String taskCode;
    private String itemTitle;
    private String createdAt;
    private String updatedAt;
    private String startedAt;
    private String finishedAt;
    private String nextRetryTime;
    private Integer progress;
    private String errorCode;
    private String errorMessage;
    private Integer retryCount;
    private Integer maxRetryCount;
    /** 当前运行阶段码（来自阶段时间线），无则 null */
    private String currentStage;
    private String currentStageLabel;
    /** processing 且超过 20 分钟无阶段推进时为 true，提示疑似卡住 */
    private boolean stalled;

    public TaskSummaryVO() {
    }

    public TaskSummaryVO(Long taskId, String taskType, String taskStatus) {
        this.taskId = taskId;
        this.taskType = taskType;
        this.taskStatus = taskStatus;
    }

    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getNextRetryTime() { return nextRetryTime; }
    public void setNextRetryTime(String nextRetryTime) { this.nextRetryTime = nextRetryTime; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer progress) { this.progress = progress; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
    public String getStartedAt() { return startedAt; }
    public void setStartedAt(String startedAt) { this.startedAt = startedAt; }
    public String getFinishedAt() { return finishedAt; }
    public void setFinishedAt(String finishedAt) { this.finishedAt = finishedAt; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }
    public Integer getMaxRetryCount() { return maxRetryCount; }
    public void setMaxRetryCount(Integer maxRetryCount) { this.maxRetryCount = maxRetryCount; }
    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }
    public String getCurrentStageLabel() { return currentStageLabel; }
    public void setCurrentStageLabel(String currentStageLabel) { this.currentStageLabel = currentStageLabel; }
    public boolean isStalled() { return stalled; }
    public void setStalled(boolean stalled) { this.stalled = stalled; }
}
