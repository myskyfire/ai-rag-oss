package com.airag.domain.task.vo;

import java.util.List;

/**
 * 单个文档的入库处理进度聚合视图（用户可查看的最小安全切片）。
 *
 * <p>供上传任务面板与文档列表时间线使用：只暴露标题、状态、进度、阶段统计与
 * 受控错误摘要，不返回 fileId / resultDetail / payload 等内部字段。</p>
 */
public class DocumentProgressVO {

    private Long itemId;
    private String title;
    private String docKey;
    private String taskCode;
    private String taskStatus;
    private Integer progress;
    private String currentStage;
    private String currentStageLabel;
    private String errorCode;
    private String errorMessage;
    /** true = 阶段已 20 分钟无推进，疑似卡住 */
    private Boolean stalled;
    private String createdAt;
    private String updatedAt;
    private List<TaskStageVO> stages;

    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDocKey() { return docKey; }
    public void setDocKey(String docKey) { this.docKey = docKey; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer progress) { this.progress = progress; }
    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }
    public String getCurrentStageLabel() { return currentStageLabel; }
    public void setCurrentStageLabel(String currentStageLabel) { this.currentStageLabel = currentStageLabel; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Boolean getStalled() { return stalled; }
    public void setStalled(Boolean stalled) { this.stalled = stalled; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
    public List<TaskStageVO> getStages() { return stages; }
    public void setStages(List<TaskStageVO> stages) { this.stages = stages; }
}
