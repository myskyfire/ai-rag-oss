package com.airag.controller.request;

import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import java.util.List;
import java.util.Map;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 文本输入 / API 推送创建知识对象请求体。
 *
 * @author Copilot
 * @since 2026-07-01
 */
public class CreateTextKnowledgeItemRequest {

    /**
     * 知识库 ID。与 kbCode 至少传一个，kbCode 优先。
     * 让 kbId 不再 @NotNull，kbCode 为空时才要求 kbId —— 校验逻辑由 Controller 处理。
     */
    private Long kbId;

    /** v1.5 新增：知识库编码，与 kbId 同时传时 kbCode 优先。传入后由 Controller 解析为 kbId */
    private String kbCode;

    @NotNull
    @Size(min = 1, max = 128)
    private String itemTitle;

    @NotNull
    @Size(min = 1, max = 32)
    private String knowledgeType;

    @NotNull
    @Size(min = 1, max = 65536)
    private String content;

    @Size(max = 32)
    private String sourceType;

    @Size(max = 32)
    private String contentType;

    @Size(max = 512)
    private String description;

    private List<String> tags;
    private Map<String, Object> metadata;
    private Map<String, Object> extAttrs;
    private Long parentId;
    private String presetTemplate;
    private String presetOverrides;

    /** 定时生效时间（可选，已有文档的新版本排期）；null 表示立即生效 */
    private String effectiveAt;

    /**
     * 外部来源唯一标识（v1.9 新增）。
     * 与 sourceType 联合用于幂等去重：同一 sourceType + sourceRef 的多次 API 推送/同步请求不会创建重复条目。
     */
    private String sourceRef;

    // ---- v1.6 知识新鲜度衰减参数 ----
    /** 衰减函数模型，默认 EXP。可选：EXP / GAUSS / LOGISTIC / LINEAR / NONE */
    private String decayModel;
    /** 半衰期天数，默认 365 */
    private Integer decayHalfLifeDays;
    /** 初始可信度 [0, 1]，默认 1.0 */
    private Double initialConfidence;
    /** 过时判定阈值 [0, 1]，默认 0.2 */
    private Double staleThreshold;

    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }

    public String getKbCode() { return kbCode; }
    public void setKbCode(String kbCode) { this.kbCode = kbCode; }

    public String getItemTitle() { return itemTitle; }
    public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }

    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public Map<String, Object> getExtAttrs() { return extAttrs; }
    public void setExtAttrs(Map<String, Object> extAttrs) { this.extAttrs = extAttrs; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public String getPresetTemplate() { return presetTemplate; }
    public void setPresetTemplate(String presetTemplate) { this.presetTemplate = presetTemplate; }

    public String getPresetOverrides() { return presetOverrides; }
    public void setPresetOverrides(String presetOverrides) { this.presetOverrides = presetOverrides; }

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

    public CreateKnowledgeItemCommand toCommand() {
        CreateKnowledgeItemCommand cmd = new CreateKnowledgeItemCommand();
        cmd.setKbId(kbId);
        cmd.setItemTitle(itemTitle);
        cmd.setKnowledgeType(knowledgeType);
        cmd.setSourceType(sourceType != null && !sourceType.isBlank() ? sourceType : "api_push");
        cmd.setContent(content);
        cmd.setContentType(contentType);
        cmd.setDescription(description);
        cmd.setTags(tags);
        cmd.setMetadata(metadata);
        cmd.setExtAttrs(extAttrs);
        cmd.setParentId(parentId);
        cmd.setPresetTemplate(presetTemplate);
        cmd.setPresetOverrides(presetOverrides);
        cmd.setEffectiveAt(effectiveAt);
        cmd.setSourceRef(sourceRef);
        cmd.setDecayModel(decayModel);
        cmd.setDecayHalfLifeDays(decayHalfLifeDays);
        cmd.setInitialConfidence(initialConfidence);
        cmd.setStaleThreshold(staleThreshold);
        return cmd;
    }
}
