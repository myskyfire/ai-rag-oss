package com.airag.controller.request;

import com.airag.domain.kb.dto.UpdateKnowledgeBaseCommand;

/**
 * 更新知识库 HTTP 请求体。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class UpdateKnowledgeBaseRequest {

    private String kbName;
    private String description;
    private String visibilityScope;
    private String status;
    private String sensitivityLevel;

    public String getKbName() { return kbName; }
    public void setKbName(String kbName) { this.kbName = kbName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSensitivityLevel() { return sensitivityLevel; }
    public void setSensitivityLevel(String sensitivityLevel) { this.sensitivityLevel = sensitivityLevel; }

    public UpdateKnowledgeBaseCommand toCommand() {
        UpdateKnowledgeBaseCommand cmd = new UpdateKnowledgeBaseCommand();
        cmd.setKbName(kbName);
        cmd.setDescription(description);
        cmd.setVisibilityScope(visibilityScope);
        cmd.setStatus(status);
        cmd.setSensitivityLevel(sensitivityLevel);
        return cmd;
    }
}
