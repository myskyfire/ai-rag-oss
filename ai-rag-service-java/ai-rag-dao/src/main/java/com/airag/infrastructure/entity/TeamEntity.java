package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 团队实体（用户自建的空间，不绑定组织架构）。
 *
 * <p>团队可表达"项目组/兴趣组/客户群"等任意语义，命名由用户决定。
 * 用户与团队的多对多关系由 {@link TeamMemberEntity} 承载。</p>
 */
@TableName("sys_team")
public class TeamEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String teamCode;
    private String teamName;
    private Long parentTeamId;
    /** 创建者用户 ID，创建后自动成为 owner 成员 */
    private Long ownerId;
    private String status;
    private String description;
    /** 团队级策略 JSON（reviewRequired 审批开关等），缺省视为审批开启 */
    private String settings;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTeamCode() { return teamCode; }
    public void setTeamCode(String teamCode) { this.teamCode = teamCode; }
    public String getTeamName() { return teamName; }
    public void setTeamName(String teamName) { this.teamName = teamName; }
    public Long getParentTeamId() { return parentTeamId; }
    public void setParentTeamId(Long parentTeamId) { this.parentTeamId = parentTeamId; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getSettings() { return settings; }
    public void setSettings(String settings) { this.settings = settings; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
