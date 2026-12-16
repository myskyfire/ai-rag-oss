package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 参数微调实验任务实体，对应 kb_tuning_task 表。
 *
 * <p>设计依据：{@code RAG自动化评测与参数微调平台设计文档.md} §10。</p>
 */
@TableName("kb_tuning_task")
public class TuningTaskEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String taskCode;
    private Long datasetId;
    private Long kbId;
    /** 参数搜索空间 JSON：{"top_k":{"type":"int","low":5,"high":30},"search_mode":{"type":"categorical","choices":["hybrid","vector"]}} */
    private String searchSpace;
    private Integer nTrials;
    /** running / completed / failed */
    private String taskStatus;
    /** 最优参数组合 JSON */
    private String bestParams;
    private Double bestScore;
    /** 全部试验结果 JSON：[{trial, params, score, metrics}] */
    private String trialResults;
    private Integer completedTrials;
    private String errorMessage;
    private Long createdBy;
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
    public String getTrialResults() { return trialResults; }
    public void setTrialResults(String trialResults) { this.trialResults = trialResults; }
    public Integer getCompletedTrials() { return completedTrials; }
    public void setCompletedTrials(Integer completedTrials) { this.completedTrials = completedTrials; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
}
