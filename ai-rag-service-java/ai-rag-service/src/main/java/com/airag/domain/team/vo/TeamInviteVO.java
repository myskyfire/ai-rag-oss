package com.airag.domain.team.vo;

import java.time.LocalDateTime;

/** 团队邀请码视图对象。 */
public class TeamInviteVO {

    private Long id;
    private Long teamId;
    private String inviteCode;
    private Long createdBy;
    private Integer maxUses;
    private Integer usedCount;
    private LocalDateTime expireAt;
    private String allowedEmail;
    private String allowedEmailDomain;
    private String status;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getInviteCode() { return inviteCode; }
    public void setInviteCode(String inviteCode) { this.inviteCode = inviteCode; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public Integer getMaxUses() { return maxUses; }
    public void setMaxUses(Integer maxUses) { this.maxUses = maxUses; }
    public Integer getUsedCount() { return usedCount; }
    public void setUsedCount(Integer usedCount) { this.usedCount = usedCount; }
    public LocalDateTime getExpireAt() { return expireAt; }
    public void setExpireAt(LocalDateTime expireAt) { this.expireAt = expireAt; }
    public String getAllowedEmail() { return allowedEmail; }
    public void setAllowedEmail(String allowedEmail) { this.allowedEmail = allowedEmail; }
    public String getAllowedEmailDomain() { return allowedEmailDomain; }
    public void setAllowedEmailDomain(String allowedEmailDomain) { this.allowedEmailDomain = allowedEmailDomain; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
