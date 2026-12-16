package com.airag.domain.kb.vo;

public class KbMemberVO {

    private Long id;
    private Long kbId;
    private Long userId;
    private String memberRole;
    private String status;
    /** 用户显示名（来自 sys_user.display_name），admin(user_id=0) 无数据库记录时为 null。 */
    private String displayName;
    /** 登录名，用于在显示名重复时区分主体。 */
    private String userName;
    private String email;

    public KbMemberVO() {
    }

    public KbMemberVO(Long id, Long kbId, Long userId, String memberRole, String status) {
        this.id = id;
        this.kbId = kbId;
        this.userId = userId;
        this.memberRole = memberRole;
        this.status = status;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getMemberRole() { return memberRole; }
    public void setMemberRole(String memberRole) { this.memberRole = memberRole; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
}
