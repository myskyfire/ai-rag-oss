package com.airag.controller.request;

import jakarta.validation.constraints.Size;

public class CreateKnowledgeItemRequest {

    /**
     * 知识库 ID。与 kbCode 至少传一个，kbCode 优先。
     * 让 kbId 不再 @NotNull，kbCode 为空时才要求 kbId —— 校验逻辑由 Controller 处理。
     */
    private Long kbId;

    /** v1.5 新增：知识库编码，与 kbId 同时传时 kbCode 优先。传入后由 Controller 解析为 kbId */
    private String kbCode;

    @Size(min = 1, max = 128)
    private String itemTitle;

    @Size(min = 1, max = 32)
    private String knowledgeType;

    @Size(min = 1, max = 32)
    private String sourceType;

    @Size(max = 512)
    private String description;

    /** 文档级预设模版 key（如 "technical_design"），上传时选择 */
    private String presetTemplate;

    /** 用户手动覆盖参数 JSON，在模版基础上微调 */
    private String presetOverrides;

    /** 父目录 ID，0 或 null 表示根目录 */
    private Long parentId;

    /**
     * 外部来源唯一标识（v1.9 新增）。
     * 与 sourceType 联合用于幂等去重：同一 sourceType + sourceRef 的多次同步请求不会创建重复条目。
     * 文件上传（UPLOAD）场景自动使用 fileHash 作为 sourceRef，通常无需手动传入。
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

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getPresetTemplate() { return presetTemplate; }
    public void setPresetTemplate(String presetTemplate) { this.presetTemplate = presetTemplate; }

    public String getPresetOverrides() { return presetOverrides; }
    public void setPresetOverrides(String presetOverrides) { this.presetOverrides = presetOverrides; }

    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public String getDecayModel() { return decayModel; }
    public void setDecayModel(String decayModel) { this.decayModel = decayModel; }

    public Integer getDecayHalfLifeDays() { return decayHalfLifeDays; }
    public void setDecayHalfLifeDays(Integer decayHalfLifeDays) { this.decayHalfLifeDays = decayHalfLifeDays; }

    public Double getInitialConfidence() { return initialConfidence; }
    public void setInitialConfidence(Double initialConfidence) { this.initialConfidence = initialConfidence; }

    public Double getStaleThreshold() { return staleThreshold; }
    public void setStaleThreshold(Double staleThreshold) { this.staleThreshold = staleThreshold; }
}
