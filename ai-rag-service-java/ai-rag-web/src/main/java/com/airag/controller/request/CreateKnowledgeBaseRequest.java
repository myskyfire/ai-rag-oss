package com.airag.controller.request;

import com.airag.domain.kb.dto.CreateKnowledgeBaseCommand;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class CreateKnowledgeBaseRequest {

    @NotNull
    @Size(min = 1, max = 64)
    private String kbCode;

    @NotNull
    @Size(min = 1, max = 128)
    private String kbName;

    @NotNull
    @Size(min = 1, max = 32)
    private String kbType;

    private Long teamId;

    @Size(min = 1, max = 32)
    private String visibilityScope;

    private Long ownerId;

    @Size(max = 512)
    private String description;

    private Long parentId;

    @Size(max = 32)
    private String sensitivityLevel;

    public CreateKnowledgeBaseCommand toCommand() {
        CreateKnowledgeBaseCommand command = new CreateKnowledgeBaseCommand();
        command.setKbCode(kbCode);
        command.setKbName(kbName);
        command.setKbType(kbType);
        command.setTeamId(teamId);
        command.setVisibilityScope(visibilityScope);
        command.setOwnerId(ownerId);
        command.setDescription(description);
        command.setParentId(parentId);
        command.setSensitivityLevel(sensitivityLevel);
        return command;
    }

    public String getKbCode() {
        return kbCode;
    }

    public void setKbCode(String kbCode) {
        this.kbCode = kbCode;
    }

    public String getKbName() {
        return kbName;
    }

    public void setKbName(String kbName) {
        this.kbName = kbName;
    }

    public String getKbType() {
        return kbType;
    }

    public void setKbType(String kbType) {
        this.kbType = kbType;
    }

    public Long getTeamId() {
        return teamId;
    }

    public void setTeamId(Long teamId) {
        this.teamId = teamId;
    }

    public String getVisibilityScope() {
        return visibilityScope;
    }

    public void setVisibilityScope(String visibilityScope) {
        this.visibilityScope = visibilityScope;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public String getSensitivityLevel() { return sensitivityLevel; }
    public void setSensitivityLevel(String sensitivityLevel) { this.sensitivityLevel = sensitivityLevel; }
}
