package com.airag.common.auth;

import java.io.Serializable;

/**
 * 用户在某个团队/工作空间的成员身份投影。
 *
 * <p>登录会话返回 memberships 列表，前端据此渲染「工作空间切换器」：
 * 一个用户可加入多个团队，每个团队拥有独立角色（owner/admin/member/readonly）。</p>
 *
 * <p>放在 common 模块，dao（组装）与 framework（登录态承载）均可引用。</p>
 *
 * @since 2026-12-17
 */
public class TeamMembershipVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long teamId;
    private String teamName;
    /** 团队编码：个人空间以 personal- 开头，前端据此把个人空间从协作团队列表里分离 */
    private String teamCode;
    /** 该团队内的角色：owner/admin/member/readonly */
    private String role;

    public TeamMembershipVO() {}

    public TeamMembershipVO(Long teamId, String teamName, String role) {
        this.teamId = teamId;
        this.teamName = teamName;
        this.role = role;
    }

    public TeamMembershipVO(Long teamId, String teamName, String teamCode, String role) {
        this.teamId = teamId;
        this.teamName = teamName;
        this.teamCode = teamCode;
        this.role = role;
    }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getTeamName() { return teamName; }
    public void setTeamName(String teamName) { this.teamName = teamName; }
    public String getTeamCode() { return teamCode; }
    public void setTeamCode(String teamCode) { this.teamCode = teamCode; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
}
