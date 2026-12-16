package com.airag.domain.item.vo;

import java.time.LocalDateTime;

/**
 * 文档摘要视图。摘要为旁路数据。
 */
public class DocumentSummaryVO {

    private Long id;
    private Long itemId;
    private String itemVersion;
    private String contentHash;
    private String status;
    private String generatedSummaryJson;
    private String confirmedSummaryJson;
    private String manualEditContent;
    private Long confirmedBy;
    private LocalDateTime confirmedAt;
    private String warningCode;
    private String errorSummary;
    private LocalDateTime generatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getItemVersion() { return itemVersion; }
    public void setItemVersion(String itemVersion) { this.itemVersion = itemVersion; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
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
    public String getWarningCode() { return warningCode; }
    public void setWarningCode(String warningCode) { this.warningCode = warningCode; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }
    public LocalDateTime getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(LocalDateTime generatedAt) { this.generatedAt = generatedAt; }
}
