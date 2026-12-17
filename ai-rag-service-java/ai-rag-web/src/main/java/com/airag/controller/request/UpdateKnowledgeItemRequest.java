package com.airag.controller.request;

import com.airag.domain.item.dto.UpdateKnowledgeItemCommand;
import java.util.List;
import java.util.Map;

/**
 * 更新知识对象 HTTP 请求体。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class UpdateKnowledgeItemRequest {

    private String itemTitle;
    private String description;
    private String visibilityScope;

    // ---- 文本内容更新字段 ----
    private String content;
    private String contentType;
    private List<String> tags;
    private Map<String, Object> metadata;
    /** 文档密级（normal/sensitive/restricted，v2.2；null 表示不更新） */
    private String classificationLevel;
    private Long parentId;

    /** 定时生效时间（可选，新版本排期）；null 表示立即生效 */
    private String effectiveAt;

    // ---- v1.6 知识新鲜度衰减参数 ----
    /** 衰减函数模型。可选：EXP / GAUSS / LOGISTIC / LINEAR / NONE */
    private String decayModel;
    /** 半衰期天数 */
    private Integer decayHalfLifeDays;
    /** 初始可信度 [0, 1] */
    private Double initialConfidence;
    /** 过时判定阈值 [0, 1] */
    private Double staleThreshold;

    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public String getClassificationLevel() { return classificationLevel; }
    public void setClassificationLevel(String classificationLevel) { this.classificationLevel = classificationLevel; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }

    public String getEffectiveAt() { return effectiveAt; }
    public void setEffectiveAt(String effectiveAt) { this.effectiveAt = effectiveAt; }

    public String getDecayModel() { return decayModel; }
    public void setDecayModel(String decayModel) { this.decayModel = decayModel; }

    public Integer getDecayHalfLifeDays() { return decayHalfLifeDays; }
    public void setDecayHalfLifeDays(Integer decayHalfLifeDays) { this.decayHalfLifeDays = decayHalfLifeDays; }

    public Double getInitialConfidence() { return initialConfidence; }
    public void setInitialConfidence(Double initialConfidence) { this.initialConfidence = initialConfidence; }

    public Double getStaleThreshold() { return staleThreshold; }
    public void setStaleThreshold(Double staleThreshold) { this.staleThreshold = staleThreshold; }

    public UpdateKnowledgeItemCommand toCommand() {
        UpdateKnowledgeItemCommand cmd = new UpdateKnowledgeItemCommand();
        cmd.setItemTitle(itemTitle);
        cmd.setDescription(description);
        cmd.setVisibilityScope(visibilityScope);
        cmd.setContent(content);
        cmd.setContentType(contentType);
        cmd.setTags(tags);
        cmd.setMetadata(metadata);
        cmd.setClassificationLevel(classificationLevel);
        cmd.setParentId(parentId);
        cmd.setEffectiveAt(effectiveAt);
        cmd.setDecayModel(decayModel);
        cmd.setDecayHalfLifeDays(decayHalfLifeDays);
        cmd.setInitialConfidence(initialConfidence);
        cmd.setStaleThreshold(staleThreshold);
        return cmd;
    }
}
