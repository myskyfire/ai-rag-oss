package com.airag.domain.team.dto;

/** 修改团队成员角色命令（ADMIN+ 可用，受防提权规则约束）。 */
public class UpdateMemberRoleCommand {

    /** 目标角色码：admin / member / readonly（不能直接授 owner，须走转让接口）。 */
    private String memberRole;

    public String getMemberRole() { return memberRole; }
    public void setMemberRole(String memberRole) { this.memberRole = memberRole; }
}
