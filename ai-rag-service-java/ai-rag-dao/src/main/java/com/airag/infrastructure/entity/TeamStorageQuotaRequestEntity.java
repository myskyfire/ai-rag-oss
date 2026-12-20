package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 团队存储额度扩容申请单，对应 sys_team_storage_quota_request 表。
 *
 * <p>轻量留痕：团队发起 → 平台管理员批准/驳回 → 结果留痕。批准时直接改团队额度，
 * 即时生效；不做多级审批、不做自动扩容。表中 status 三态：PENDING/APPROVED/REJECTED。</p>
 */
@TableName("sys_team_storage_quota_request")
public class TeamStorageQuotaRequestEntity {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private Long teamId;
    private Long requestedBytes;
    private Long currentBytes;
    private String reason;
    private String status;
    private Long applicantId;
    private String applicantName;
    private Long decidedBy;
    private String decisionNote;
    private LocalDateTime createdAt;
    private LocalDateTime decidedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public Long getRequestedBytes() { return requestedBytes; }
    public void setRequestedBytes(Long requestedBytes) { this.requestedBytes = requestedBytes; }
    public Long getCurrentBytes() { return currentBytes; }
    public void setCurrentBytes(Long currentBytes) { this.currentBytes = currentBytes; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getApplicantId() { return applicantId; }
    public void setApplicantId(Long applicantId) { this.applicantId = applicantId; }
    public String getApplicantName() { return applicantName; }
    public void setApplicantName(String applicantName) { this.applicantName = applicantName; }
    public Long getDecidedBy() { return decidedBy; }
    public void setDecidedBy(Long decidedBy) { this.decidedBy = decidedBy; }
    public String getDecisionNote() { return decisionNote; }
    public void setDecisionNote(String decisionNote) { this.decisionNote = decisionNote; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime decidedAt) { this.decidedAt = decidedAt; }
}
