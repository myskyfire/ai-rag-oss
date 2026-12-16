package com.airag.domain.team.dto;

/** 生成团队邀请码命令。 */
public class CreateTeamInviteCommand {

    /** 最大使用次数，0 或 null 表示不限 */
    private Integer maxUses;
    /** 有效期（小时），null 或 0 表示永不过期 */
    private Integer expireHours;
    /** 限定邮箱（精确匹配，可选；null 表示不限） */
    private String allowedEmail;
    /** 限定邮箱域名（如 company.com，可选；null 表示不限） */
    private String allowedEmailDomain;

    public Integer getMaxUses() { return maxUses; }
    public void setMaxUses(Integer maxUses) { this.maxUses = maxUses; }
    public Integer getExpireHours() { return expireHours; }
    public void setExpireHours(Integer expireHours) { this.expireHours = expireHours; }
    public String getAllowedEmail() { return allowedEmail; }
    public void setAllowedEmail(String allowedEmail) { this.allowedEmail = allowedEmail; }
    public String getAllowedEmailDomain() { return allowedEmailDomain; }
    public void setAllowedEmailDomain(String allowedEmailDomain) { this.allowedEmailDomain = allowedEmailDomain; }
}
