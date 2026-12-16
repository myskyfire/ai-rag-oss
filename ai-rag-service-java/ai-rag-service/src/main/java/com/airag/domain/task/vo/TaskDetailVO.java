package com.airag.domain.task.vo;

import java.util.Map;

/**
 * 任务详情视图。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class TaskDetailVO {

    private Long taskId;
    private String taskCode;
    private String taskType;
    private String taskStatus;
    private Long itemId;
    private Long fileId;
    private String sourceType;
    private Map<String, Object> resultDetail;
    private String errorCode;
    private String errorMessage;
    private Integer retryCount;
    private Integer maxRetryCount;
    private String startedAt;
    private String finishedAt;
    private String nextRetryTime;
    private String updatedAt;
    private Integer progress;

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public String getTaskCode() {
        return taskCode;
    }

    public void setTaskCode(String taskCode) {
        this.taskCode = taskCode;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public String getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public Long getItemId() {
        return itemId;
    }

    public void setItemId(Long itemId) {
        this.itemId = itemId;
    }

    public Long getFileId() {
        return fileId;
    }

    public void setFileId(Long fileId) {
        this.fileId = fileId;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public Map<String, Object> getResultDetail() {
        return resultDetail;
    }

    public void setResultDetail(Map<String, Object> resultDetail) {
        this.resultDetail = resultDetail;
    }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }
    public Integer getMaxRetryCount() { return maxRetryCount; }
    public void setMaxRetryCount(Integer maxRetryCount) { this.maxRetryCount = maxRetryCount; }
    public String getStartedAt() { return startedAt; }
    public void setStartedAt(String startedAt) { this.startedAt = startedAt; }
    public String getFinishedAt() { return finishedAt; }
    public void setFinishedAt(String finishedAt) { this.finishedAt = finishedAt; }
    public String getNextRetryTime() { return nextRetryTime; }
    public void setNextRetryTime(String nextRetryTime) { this.nextRetryTime = nextRetryTime; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer progress) { this.progress = progress; }
}