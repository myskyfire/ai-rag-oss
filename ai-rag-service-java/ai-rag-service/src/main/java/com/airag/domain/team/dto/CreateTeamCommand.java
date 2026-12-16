package com.airag.domain.team.dto;

/** 创建团队命令。 */
public class CreateTeamCommand {

    private String teamName;
    private String description;

    public String getTeamName() { return teamName; }
    public void setTeamName(String teamName) { this.teamName = teamName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
}
