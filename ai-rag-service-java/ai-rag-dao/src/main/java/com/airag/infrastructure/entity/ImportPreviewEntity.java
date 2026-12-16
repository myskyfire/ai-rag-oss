package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 导入前真实解析预览草稿实体，对应 kb_import_preview 表。
 *
 * <p>预览草稿仅承载短期受控内容与解析/质量报告，不写入 kb_item、kb_chunk、向量库或检索引擎；
 * 确认提交后由 {@code KnowledgeItemDomainService} 走正式入库链路。</p>
 */
@TableName("kb_import_preview")
public class ImportPreviewEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String previewCode;
    private Long ownerUserId;
    private Long kbId;
    private String sourceType;
    private String sourceRef;
    private String fileName;
    private String contentType;
    private String parseMode;
    private String contentHash;
    private String rawContent;
    private String rawObjectRef;
    private String parserName;
    private String parserVersion;
    private String configSnapshotJson;
    private String resultSummaryJson;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime committedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getPreviewCode() { return previewCode; }
    public void setPreviewCode(String previewCode) { this.previewCode = previewCode; }
    public Long getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getParseMode() { return parseMode; }
    public void setParseMode(String parseMode) { this.parseMode = parseMode; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getRawContent() { return rawContent; }
    public void setRawContent(String rawContent) { this.rawContent = rawContent; }
    public String getRawObjectRef() { return rawObjectRef; }
    public void setRawObjectRef(String rawObjectRef) { this.rawObjectRef = rawObjectRef; }
    public String getParserName() { return parserName; }
    public void setParserName(String parserName) { this.parserName = parserName; }
    public String getParserVersion() { return parserVersion; }
    public void setParserVersion(String parserVersion) { this.parserVersion = parserVersion; }
    public String getConfigSnapshotJson() { return configSnapshotJson; }
    public void setConfigSnapshotJson(String configSnapshotJson) { this.configSnapshotJson = configSnapshotJson; }
    public String getResultSummaryJson() { return resultSummaryJson; }
    public void setResultSummaryJson(String resultSummaryJson) { this.resultSummaryJson = resultSummaryJson; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getCommittedAt() { return committedAt; }
    public void setCommittedAt(LocalDateTime committedAt) { this.committedAt = committedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
