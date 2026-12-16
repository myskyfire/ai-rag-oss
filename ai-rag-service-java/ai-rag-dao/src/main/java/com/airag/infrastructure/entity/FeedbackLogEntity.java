package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.airag.domain.enums.FeedbackType;
import java.time.LocalDateTime;

/**
 * 反馈日志实体，对应 log_feedback 表。
 */
@TableName("log_feedback")
public class FeedbackLogEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long queryLogId;
    private Long userId;
    private FeedbackType feedbackType;
    private String feedbackText;
    private String category;
    private String triageStatus;
    private Long reviewerId;
    private String triageReason;
    private String resolution;
    private Long relatedItemId;
    private String relatedItemVersion;
    private Long evalDatasetId;
    private Long evalCaseId;
    private String dedupeKey;
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // 派生分派字段：不落库，查询时由 FeedbackRoutingService 填充
    @TableField(exist = false)
    private String assigneeRole;
    @TableField(exist = false)
    private String suggestedAction;
    @TableField(exist = false)
    private Long suggestedAssignee;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getQueryLogId() { return queryLogId; }
    public void setQueryLogId(Long queryLogId) { this.queryLogId = queryLogId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public FeedbackType getFeedbackType() { return feedbackType; }
    public void setFeedbackType(FeedbackType feedbackType) { this.feedbackType = feedbackType; }
    public String getFeedbackText() { return feedbackText; }
    public void setFeedbackText(String feedbackText) { this.feedbackText = feedbackText; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getTriageStatus() { return triageStatus; }
    public void setTriageStatus(String triageStatus) { this.triageStatus = triageStatus; }
    public Long getReviewerId() { return reviewerId; }
    public void setReviewerId(Long reviewerId) { this.reviewerId = reviewerId; }
    public String getTriageReason() { return triageReason; }
    public void setTriageReason(String triageReason) { this.triageReason = triageReason; }
    public String getResolution() { return resolution; }
    public void setResolution(String resolution) { this.resolution = resolution; }
    public Long getRelatedItemId() { return relatedItemId; }
    public void setRelatedItemId(Long relatedItemId) { this.relatedItemId = relatedItemId; }
    public String getRelatedItemVersion() { return relatedItemVersion; }
    public void setRelatedItemVersion(String relatedItemVersion) { this.relatedItemVersion = relatedItemVersion; }
    public Long getEvalDatasetId() { return evalDatasetId; }
    public void setEvalDatasetId(Long evalDatasetId) { this.evalDatasetId = evalDatasetId; }
    public Long getEvalCaseId() { return evalCaseId; }
    public void setEvalCaseId(Long evalCaseId) { this.evalCaseId = evalCaseId; }
    public String getDedupeKey() { return dedupeKey; }
    public void setDedupeKey(String dedupeKey) { this.dedupeKey = dedupeKey; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public String getAssigneeRole() { return assigneeRole; }
    public void setAssigneeRole(String assigneeRole) { this.assigneeRole = assigneeRole; }
    public String getSuggestedAction() { return suggestedAction; }
    public void setSuggestedAction(String suggestedAction) { this.suggestedAction = suggestedAction; }
    public Long getSuggestedAssignee() { return suggestedAssignee; }
    public void setSuggestedAssignee(Long suggestedAssignee) { this.suggestedAssignee = suggestedAssignee; }
}
