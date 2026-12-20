package com.airag.framework.auth.model;

import com.airag.common.auth.TeamMembershipVO;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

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
    /** 团队角色：owner/admin/member/readonly（按当前激活团队 sys_team_member.member_role 解析） */
    private String teamRole;
    /** 用户加入的所有工作空间（团队）及各自角色，供前端工作空间切换器使用 */
    private List<TeamMembershipVO> memberships = new ArrayList<>();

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
    public String getTeamRole() { return teamRole; }
    public void setTeamRole(String teamRole) { this.teamRole = teamRole; }
    public List<TeamMembershipVO> getMemberships() { return memberships; }
    public void setMemberships(List<TeamMembershipVO> memberships) {
        this.memberships = memberships == null ? new ArrayList<>() : memberships;
    }

    /** 隐藏密码后的安全副本，用于返回给前端 */
    public SimpleLoginUser safeCopy() {
        SimpleLoginUser u = new SimpleLoginUser();
        u.userId = this.userId;
        u.username = this.username;
        u.displayName = this.displayName;
        u.role = this.role;
        u.teamId = this.teamId;
        u.platformAdmin = this.platformAdmin;
        u.teamRole = this.teamRole;
        u.memberships = new ArrayList<>(this.memberships);
        return u;
    }
}
