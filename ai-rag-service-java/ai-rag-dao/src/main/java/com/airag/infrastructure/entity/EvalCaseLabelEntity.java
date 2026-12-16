package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测用例标签实体，对应 kb_eval_case_label 表。
 */
@TableName("kb_eval_case_label")
public class EvalCaseLabelEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long caseId;
    private String labelName;
    private String labelValue;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public String getLabelName() { return labelName; }
    public void setLabelName(String labelName) { this.labelName = labelName; }
    public String getLabelValue() { return labelValue; }
    public void setLabelValue(String labelValue) { this.labelValue = labelValue; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
