package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测基线实体，对应 kb_eval_baseline 表。
 */
@TableName("kb_eval_baseline")
public class EvalBaselineEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private Long datasetId;
    private Long taskId;
    private String configScope;
    private Long promotedBy;
    private LocalDateTime promotedAt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    public String getConfigScope() { return configScope; }
    public void setConfigScope(String configScope) { this.configScope = configScope; }
    public Long getPromotedBy() { return promotedBy; }
    public void setPromotedBy(Long promotedBy) { this.promotedBy = promotedBy; }
    public LocalDateTime getPromotedAt() { return promotedAt; }
    public void setPromotedAt(LocalDateTime promotedAt) { this.promotedAt = promotedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
