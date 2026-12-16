package com.airag.domain.team.dto;

/** 凭邀请码加入团队命令。 */
public class JoinTeamByInviteCommand {

    private String inviteCode;

    public String getInviteCode() { return inviteCode; }
    public void setInviteCode(String inviteCode) { this.inviteCode = inviteCode; }
}
