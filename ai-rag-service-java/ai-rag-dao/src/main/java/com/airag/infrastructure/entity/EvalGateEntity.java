package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 评测质量门禁实体，对应 kb_eval_gate 表。
 *
 * <p>{@code report_only=1} 时仅报告不阻断；置 0 后评测完成时按 policy_json 评估，
 * 未达标则把任务标记为 gate fail（阻断发布候选）。</p>
 */
@TableName("kb_eval_gate")
public class EvalGateEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private String policyJson;
    private Boolean reportOnly;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getPolicyJson() { return policyJson; }
    public void setPolicyJson(String policyJson) { this.policyJson = policyJson; }
    public Boolean getReportOnly() { return reportOnly; }
    public void setReportOnly(Boolean reportOnly) { this.reportOnly = reportOnly; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
