package com.airag.domain.model.dto;

/**
 * 远程拉取到的单个模型条目。
 *
 * <p>模型类型由 {@code ModelDiscoveryService} 依据模型 ID 关键字推断，
 * 前端选中后据此自动填充表单的模型类型字段。</p>
 *
 * @author Copilot
 * @since 2026-12-12
 */
public class ModelDiscoveryItem {

    /** 模型 ID，如 text-embedding-v3 */
    private String modelId;

    /** 归属方（来自 owned_by），可能为 null */
    private String ownedBy;

    /** 推断出的模型类型：embedding/reranker/llm/multimodal/multimodal_embedding/file_processing */
    private String suggestedType;

    public ModelDiscoveryItem() {
    }

    public ModelDiscoveryItem(String modelId, String ownedBy, String suggestedType) {
        this.modelId = modelId;
        this.ownedBy = ownedBy;
        this.suggestedType = suggestedType;
    }

    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }

    public String getOwnedBy() { return ownedBy; }
    public void setOwnedBy(String ownedBy) { this.ownedBy = ownedBy; }

    public String getSuggestedType() { return suggestedType; }
    public void setSuggestedType(String suggestedType) { this.suggestedType = suggestedType; }
}
