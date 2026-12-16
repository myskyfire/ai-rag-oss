package com.airag.domain.item.vo;

/**
 * 异步任务引用信息。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class AsyncTaskRefVO {

    private Long taskId;
    private String taskCode;
    private String taskType;
    private String taskStatus;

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
}