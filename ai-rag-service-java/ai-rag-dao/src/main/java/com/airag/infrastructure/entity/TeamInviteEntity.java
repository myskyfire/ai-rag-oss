package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 团队邀请码实体。
 *
 * <p>团队不对外公开，只能通过已有成员生成的邀请码加入。</p>
 */
@TableName("sys_team_invite")
public class TeamInviteEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long teamId;
    private String inviteCode;
    private Long createdBy;
    /** 最大使用次数，0 表示不限 */
    private Integer maxUses;
    private Integer usedCount;
    /** 过期时间，null 表示永不过期 */
    private LocalDateTime expireAt;
    /** 限定邮箱（精确匹配、小写；null 表示不限） */
    private String allowedEmail;
    /** 限定邮箱域名（如 company.com；null 表示不限） */
    private String allowedEmailDomain;
    /** active=可用，disabled=已停用 */
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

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
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
