package com.airag.framework.auth.model;

import java.io.Serializable;

/**
 * 简单登录用户模型（本地配置账号，不接 SSO）。
 *
 * @author Copilot
 * @since 2026-07-01
 */
public class SimpleLoginUser implements Serializable {

    private static final long serialVersionUID = 1L;

    private String userId;
    private String username;
    private String password;
    private String displayName;
    /** admin=管理员（全量权限），user=普通用户（按 teamId 限制） */
    private String role;
    /** 团队/部门 ID，admin 为 null */
    private Long teamId;
    /** 平台超级管理员（独立于团队 RBAC，来自 sys_user.is_platform_admin） */
    private boolean platformAdmin;

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public boolean isPlatformAdmin() { return platformAdmin; }
    public void setPlatformAdmin(boolean platformAdmin) { this.platformAdmin = platformAdmin; }

    /** 隐藏密码后的安全副本，用于返回给前端 */
    public SimpleLoginUser safeCopy() {
        SimpleLoginUser u = new SimpleLoginUser();
        u.userId = this.userId;
        u.username = this.username;
        u.displayName = this.displayName;
        u.role = this.role;
        u.teamId = this.teamId;
        u.platformAdmin = this.platformAdmin;
        return u;
    }
}
