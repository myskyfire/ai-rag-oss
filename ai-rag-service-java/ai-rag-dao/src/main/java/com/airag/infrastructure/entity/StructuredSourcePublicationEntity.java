package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 结构化来源发布的持久化幂等记录。
 *
 * <p>唯一键保障同一经验证调用方在同一知识库和来源范围内，使用同一 Idempotency-Key
 * 只会拥有一次逻辑发布。{@code publicationStatus}、正文、声明关系和正文锚点状态彼此独立：
 * 正文异步完成后才允许补锚；图恢复的重试次数、下次时间和租约均持久化，以支持跨实例恢复。</p>
 */
@TableName("kb_structured_source_publication")
public class StructuredSourcePublicationEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String callerSysId;
    private Long kbId;
    private String sourceNamespace;
    private String sourceRef;
    private String idempotencyKey;
    private String requestDigest;
    private String sourceType;
    private String templateId;
    private String templateVersion;
    private String inputFormat;
    private String manifestJson;
    private String publicationStatus;
    private String bodyStatus;
    private String relationshipStatus;
    private String anchorStatus;
    private String responseJson;
    private String errorSummary;
    private Integer graphRetryCount;
    private LocalDateTime graphNextRetryAt;
    private LocalDateTime graphLeaseUntil;
    private String traceId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCallerSysId() { return callerSysId; }
    public void setCallerSysId(String callerSysId) { this.callerSysId = callerSysId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceNamespace() { return sourceNamespace; }
    public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getRequestDigest() { return requestDigest; }
    public void setRequestDigest(String requestDigest) { this.requestDigest = requestDigest; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getTemplateId() { return templateId; }
    public void setTemplateId(String templateId) { this.templateId = templateId; }
    public String getTemplateVersion() { return templateVersion; }
    public void setTemplateVersion(String templateVersion) { this.templateVersion = templateVersion; }
    public String getInputFormat() { return inputFormat; }
    public void setInputFormat(String inputFormat) { this.inputFormat = inputFormat; }
    public String getManifestJson() { return manifestJson; }
    public void setManifestJson(String manifestJson) { this.manifestJson = manifestJson; }
    public String getPublicationStatus() { return publicationStatus; }
    public void setPublicationStatus(String publicationStatus) { this.publicationStatus = publicationStatus; }
    public String getBodyStatus() { return bodyStatus; }
    public void setBodyStatus(String bodyStatus) { this.bodyStatus = bodyStatus; }
    public String getRelationshipStatus() { return relationshipStatus; }
    public void setRelationshipStatus(String relationshipStatus) { this.relationshipStatus = relationshipStatus; }
    public String getAnchorStatus() { return anchorStatus; }
    public void setAnchorStatus(String anchorStatus) { this.anchorStatus = anchorStatus; }
    public String getResponseJson() { return responseJson; }
    public void setResponseJson(String responseJson) { this.responseJson = responseJson; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }
    public Integer getGraphRetryCount() { return graphRetryCount; }
    public void setGraphRetryCount(Integer graphRetryCount) { this.graphRetryCount = graphRetryCount; }
    public LocalDateTime getGraphNextRetryAt() { return graphNextRetryAt; }
    public void setGraphNextRetryAt(LocalDateTime graphNextRetryAt) { this.graphNextRetryAt = graphNextRetryAt; }
    public LocalDateTime getGraphLeaseUntil() { return graphLeaseUntil; }
    public void setGraphLeaseUntil(LocalDateTime graphLeaseUntil) { this.graphLeaseUntil = graphLeaseUntil; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
}
