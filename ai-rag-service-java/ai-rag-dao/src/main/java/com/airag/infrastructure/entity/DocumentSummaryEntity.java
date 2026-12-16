package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 文档结构化摘要实体，对应 kb_document_summary 表。
 *
 * <p>摘要生成是旁路能力：失败仅标记摘要失败，不改变知识对象的 indexed 状态。</p>
 */
@TableName("kb_document_summary")
public class DocumentSummaryEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long itemId;
    private String itemVersion;
    private String contentHash;
    private String summarySchemaVersion;
    private String promptVersion;
    private String modelId;
    private String status;
    private String generatedSummaryJson;
    private String confirmedSummaryJson;
    private String manualEditContent;
    private Long confirmedBy;
    private LocalDateTime confirmedAt;
    private LocalDateTime regenerateRequestedAt;
    private String warningCode;
    private String errorSummary;
    private LocalDateTime generatedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getItemVersion() { return itemVersion; }
    public void setItemVersion(String itemVersion) { this.itemVersion = itemVersion; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getSummarySchemaVersion() { return summarySchemaVersion; }
    public void setSummarySchemaVersion(String summarySchemaVersion) { this.summarySchemaVersion = summarySchemaVersion; }
    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) { this.promptVersion = promptVersion; }
    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getGeneratedSummaryJson() { return generatedSummaryJson; }
    public void setGeneratedSummaryJson(String generatedSummaryJson) { this.generatedSummaryJson = generatedSummaryJson; }
    public String getConfirmedSummaryJson() { return confirmedSummaryJson; }
    public void setConfirmedSummaryJson(String confirmedSummaryJson) { this.confirmedSummaryJson = confirmedSummaryJson; }
    public String getManualEditContent() { return manualEditContent; }
    public void setManualEditContent(String manualEditContent) { this.manualEditContent = manualEditContent; }
    public Long getConfirmedBy() { return confirmedBy; }
    public void setConfirmedBy(Long confirmedBy) { this.confirmedBy = confirmedBy; }
    public LocalDateTime getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(LocalDateTime confirmedAt) { this.confirmedAt = confirmedAt; }
    public LocalDateTime getRegenerateRequestedAt() { return regenerateRequestedAt; }
    public void setRegenerateRequestedAt(LocalDateTime regenerateRequestedAt) { this.regenerateRequestedAt = regenerateRequestedAt; }
    public String getWarningCode() { return warningCode; }
    public void setWarningCode(String warningCode) { this.warningCode = warningCode; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }
    public LocalDateTime getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(LocalDateTime generatedAt) { this.generatedAt = generatedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
