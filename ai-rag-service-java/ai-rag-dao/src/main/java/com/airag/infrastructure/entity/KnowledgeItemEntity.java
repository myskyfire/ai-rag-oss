package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.airag.domain.enums.SourceType;

import java.time.LocalDateTime;

@TableName("kb_item")
public class KnowledgeItemEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private Long teamId;
    private String title;
    private String knowledgeType;
    private String ingestMode;
    /** 连接器类型 code（开放字符串，支持自定义扩展源，不再限定枚举）。 */
    private String sourceType;
    /** 稳定文档身份 docKey；内容变化不应改变它。 */
    private String sourceRef;
    /** 内容指纹；与 docKey 分离，用于同库重复上传的防重。 */
    @TableField("content_hash")
    private String contentHash;
    private Long fileId;
    private String summary;
    private String visibilityScope;
    private Long ownerId;
    private String status;
    private String parseMode;
    private String parseStatus;
    private String vectorStatus;
    private String indexStatus;
    private Long latestTaskId;
    private Integer currentVersion;
    private Integer effectiveVersion;
    private Integer isDeleted;
    private Long createdBy;
    @TableField("updated_at")
    private LocalDateTime updateTime;
    @TableField("created_at")
    private LocalDateTime createdAt;
    private Long parentId;
    @TableField("ext_attrs")
    private String extAttrs;  // P1: 扩展属性 JSON，存放 tags/metadata 等扩展字段
    @TableField("acl_json")
    private String aclJson;   // P3: 文档级 ACL JSON（源端权限继承，inherit/public/restricted）

    /**
     * 生命周期状态（能力 3）：active / archived / pending_purge。
     *
     * <p>与 {@link #status} 正交：status 管「数据处理阶段」，本字段管「治理策略做了什么」。
     * 一个条目可以同时是 {@code status=active} + {@code lifecycleState=archived}。</p>
     */
    @TableField("lifecycle_state")
    private String lifecycleState;

    /**
     * 进入当前生命周期状态的时间。
     *
     * <p>不能复用 {@code updated_at}：任何一次元数据修改都会刷新它，导致清理宽限期被无限延长。</p>
     */
    @TableField("lifecycle_updated_at")
    private LocalDateTime lifecycleUpdatedAt;

    /**
     * 审批发布态（P1-7）：draft / in_review / published / deprecated / archived。
     * 与 lifecycleState 正交；存量默认 published。
     */
    @TableField("review_status")
    private String reviewStatus;
    @TableField("steward")
    private String steward;
    @TableField("reviewer")
    private String reviewer;
    @TableField("submitted_at")
    private LocalDateTime submittedAt;
    @TableField("review_comment")
    private String reviewComment;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }
    public String getIngestMode() { return ingestMode; }
    public void setIngestMode(String ingestMode) { this.ingestMode = ingestMode; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    /** 兼容旧调用：允许仍以枚举赋值。 */
    public void setSourceType(SourceType sourceType) {
        this.sourceType = sourceType == null ? null : sourceType.getCode();
    }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getParseMode() { return parseMode; }
    public void setParseMode(String parseMode) { this.parseMode = parseMode; }
    public String getParseStatus() { return parseStatus; }
    public void setParseStatus(String parseStatus) { this.parseStatus = parseStatus; }
    public String getVectorStatus() { return vectorStatus; }
    public void setVectorStatus(String vectorStatus) { this.vectorStatus = vectorStatus; }
    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }
    public Long getLatestTaskId() { return latestTaskId; }
    public void setLatestTaskId(Long latestTaskId) { this.latestTaskId = latestTaskId; }
    public Integer getCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(Integer currentVersion) { this.currentVersion = currentVersion; }
    public Integer getEffectiveVersion() { return effectiveVersion; }
    public void setEffectiveVersion(Integer effectiveVersion) { this.effectiveVersion = effectiveVersion; }
    public Integer getIsDeleted() { return isDeleted; }
    public void setIsDeleted(Integer isDeleted) { this.isDeleted = isDeleted; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public String getExtAttrs() { return extAttrs; }
    public void setExtAttrs(String extAttrs) { this.extAttrs = extAttrs; }
    public String getAclJson() { return aclJson; }
    public void setAclJson(String aclJson) { this.aclJson = aclJson; }
    public String getLifecycleState() { return lifecycleState; }
    public void setLifecycleState(String lifecycleState) { this.lifecycleState = lifecycleState; }
    public LocalDateTime getLifecycleUpdatedAt() { return lifecycleUpdatedAt; }
    public void setLifecycleUpdatedAt(LocalDateTime lifecycleUpdatedAt) { this.lifecycleUpdatedAt = lifecycleUpdatedAt; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getSteward() { return steward; }
    public void setSteward(String steward) { this.steward = steward; }
    public String getReviewer() { return reviewer; }
    public void setReviewer(String reviewer) { this.reviewer = reviewer; }
    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(LocalDateTime submittedAt) { this.submittedAt = submittedAt; }
    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }
}