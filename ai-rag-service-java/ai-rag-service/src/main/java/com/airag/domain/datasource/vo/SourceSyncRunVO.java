package com.airag.domain.datasource.vo;

import com.airag.domain.task.vo.TaskSummaryVO;
import java.time.LocalDateTime;
import java.util.List;

/** 普通数据源同步批次的受控控制面视图。 */
public class SourceSyncRunVO {
    private Long id;
    private String runCode;
    private String status;
    private String phase;
    private Integer progressPercent;
    private String traceId;
    private String sourceType;
    private String syncScope;
    private Boolean force;
    private Integer totalItems;
    private Integer syncedCount;
    private Integer createdCount;
    private Integer updatedCount;
    private Integer unchangedCount;
    private Integer deletedCount;
    private Integer failedCount;
    private Integer followupTaskCount;
    private String errorCode;
    private String errorSummary;
    private String resultSummaryJson;
    private LocalDateTime acceptedAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private TaskSummaryVO task;
    /** API 推送受理时确认的文档身份；其他同步类型为空。 */
    private List<ApiPushItemResultVO> items;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRunCode() { return runCode; }
    public void setRunCode(String runCode) { this.runCode = runCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPhase() { return phase; }
    public void setPhase(String phase) { this.phase = phase; }
    public Integer getProgressPercent() { return progressPercent; }
    public void setProgressPercent(Integer progressPercent) { this.progressPercent = progressPercent; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSyncScope() { return syncScope; }
    public void setSyncScope(String syncScope) { this.syncScope = syncScope; }
    public Boolean getForce() { return force; }
    public void setForce(Boolean force) { this.force = force; }
    public Integer getTotalItems() { return totalItems; }
    public void setTotalItems(Integer totalItems) { this.totalItems = totalItems; }
    public Integer getSyncedCount() { return syncedCount; }
    public void setSyncedCount(Integer syncedCount) { this.syncedCount = syncedCount; }
    public Integer getCreatedCount() { return createdCount; }
    public void setCreatedCount(Integer createdCount) { this.createdCount = createdCount; }
    public Integer getUpdatedCount() { return updatedCount; }
    public void setUpdatedCount(Integer updatedCount) { this.updatedCount = updatedCount; }
    public Integer getUnchangedCount() { return unchangedCount; }
    public void setUnchangedCount(Integer unchangedCount) { this.unchangedCount = unchangedCount; }
    public Integer getDeletedCount() { return deletedCount; }
    public void setDeletedCount(Integer deletedCount) { this.deletedCount = deletedCount; }
    public Integer getFailedCount() { return failedCount; }
    public void setFailedCount(Integer failedCount) { this.failedCount = failedCount; }
    public Integer getFollowupTaskCount() { return followupTaskCount; }
    public void setFollowupTaskCount(Integer followupTaskCount) { this.followupTaskCount = followupTaskCount; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }
    public String getResultSummaryJson() { return resultSummaryJson; }
    public void setResultSummaryJson(String resultSummaryJson) { this.resultSummaryJson = resultSummaryJson; }
    public LocalDateTime getAcceptedAt() { return acceptedAt; }
    public void setAcceptedAt(LocalDateTime acceptedAt) { this.acceptedAt = acceptedAt; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public TaskSummaryVO getTask() { return task; }
    public void setTask(TaskSummaryVO task) { this.task = task; }
    public List<ApiPushItemResultVO> getItems() { return items; }
    public void setItems(List<ApiPushItemResultVO> items) { this.items = items; }
}
