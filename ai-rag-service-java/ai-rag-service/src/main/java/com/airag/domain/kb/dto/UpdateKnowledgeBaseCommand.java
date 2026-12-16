package com.airag.domain.kb.dto;

/**
 * 更新知识库命令。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class UpdateKnowledgeBaseCommand {

    /** 知识库名称 */
    private String kbName;

    /** 描述 */
    private String description;

    /** 可见性范围 */
    private String visibilityScope;

    /** 状态 */
    private String status;
    /** 敏感度标签：normal / sensitive / restricted */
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
}
