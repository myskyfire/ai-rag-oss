package com.airag.domain.team.vo;

/** 团队成员视图对象。 */
public class TeamMemberVO {

    private Long id;
    private Long teamId;
    private Long userId;
    /** 显示名称（如「张三」），给人看的；可能重名 */
    private String displayName;
    /** 登录名（唯一），作为区分同名的稳定标识 */
    private String userName;
    private String memberRole;
    private String status;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getMemberRole() { return memberRole; }
    public void setMemberRole(String memberRole) { this.memberRole = memberRole; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
