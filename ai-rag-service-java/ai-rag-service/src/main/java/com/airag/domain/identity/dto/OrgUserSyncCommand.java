package com.airag.domain.identity.dto;

/**
 * A2/A4：SSO/HR 组织用户同步命令。
 *
 * <p>只承载外部系统已有的用户属性，不含密码（外部账号无本地密码）。
 * 部门/工号/职级落在 sys_user.user_code 与 ext_attrs，不自建 HR 系统。</p>
 */
public class OrgUserSyncCommand {

    /** 工号/用户唯一编码（同步锚点，必填）。 */
    private String userCode;
    /** 登录名（缺省取 userCode）。 */
    private String userName;
    private String displayName;
    private String email;
    private String mobile;
    /** 部门（写入 ext_attrs.department）。 */
    private String department;
    /** 职级（写入 ext_attrs.jobLevel）。 */
    private String jobLevel;
    /** 同步来源标识（如 sid / cas / hr），写入 ext_attrs.syncSource。 */
    private String source;

    public String getUserCode() { return userCode; }
    public void setUserCode(String userCode) { this.userCode = userCode; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public String getJobLevel() { return jobLevel; }
    public void setJobLevel(String jobLevel) { this.jobLevel = jobLevel; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
