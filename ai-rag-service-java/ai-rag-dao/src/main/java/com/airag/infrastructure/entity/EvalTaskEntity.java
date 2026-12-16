package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测任务实体，对应 kb_eval_task 表。
 */
@TableName("kb_eval_task")
public class EvalTaskEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String taskCode;
    private Long datasetId;
    private Long kbId;
    private String taskStatus;
    private String evalConfig;
    private Integer totalCases;
    private Integer completedCases;
    private String metricSummary;
    private String errorMessage;
    private String evalMode;
    private String snapshotJson;
    private String rubricVersion;
    private String provenanceChecksum;
    private String gateStatus;
    private String gateReportJson;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public String getEvalConfig() { return evalConfig; }
    public void setEvalConfig(String evalConfig) { this.evalConfig = evalConfig; }
    public Integer getTotalCases() { return totalCases; }
    public void setTotalCases(Integer totalCases) { this.totalCases = totalCases; }
    public Integer getCompletedCases() { return completedCases; }
    public void setCompletedCases(Integer completedCases) { this.completedCases = completedCases; }
    public String getMetricSummary() { return metricSummary; }
    public void setMetricSummary(String metricSummary) { this.metricSummary = metricSummary; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
    public String getSnapshotJson() { return snapshotJson; }
    public void setSnapshotJson(String snapshotJson) { this.snapshotJson = snapshotJson; }
    public String getRubricVersion() { return rubricVersion; }
    public void setRubricVersion(String rubricVersion) { this.rubricVersion = rubricVersion; }
    public String getProvenanceChecksum() { return provenanceChecksum; }
    public void setProvenanceChecksum(String provenanceChecksum) { this.provenanceChecksum = provenanceChecksum; }
    public String getGateStatus() { return gateStatus; }
    public void setGateStatus(String gateStatus) { this.gateStatus = gateStatus; }
    public String getGateReportJson() { return gateReportJson; }
    public void setGateReportJson(String gateReportJson) { this.gateReportJson = gateReportJson; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
