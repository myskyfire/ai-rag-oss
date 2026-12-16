package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测用例实体，对应 kb_eval_case 表。
 */
@TableName("kb_eval_case")
public class EvalCaseEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long datasetId;
    private String question;
    private String expectedAnswer;
    private String expectedDocIds;
    private String expectedChunkIds;
    /** 评测模式：id=物理 ID 比对，anchor=语义锚点匹配。默认 id 以兼容历史数据。 */
    private String evalMode;
    /** 语义锚点定义 JSON：{expected:[anchor_id], forbidden:[anchor_id], scope:[逻辑文档键]} */
    private String anchorJson;
    /** 来源用例稳定键（gold case id，如 simple-001） */
    private String caseKey;
    private Long sourceQueryLogId;
    private String difficulty;
    private Integer sortOrder;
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
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
