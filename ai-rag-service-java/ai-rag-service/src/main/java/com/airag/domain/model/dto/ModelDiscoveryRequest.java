package com.airag.domain.model.dto;

/**
 * 模型列表拉取请求。
 *
 * <p>管理员在模型配置页填写 Base URL 与 API Key 后，由后端代为调用
 * OpenAI 兼容的 {@code /models} 接口拉取可用模型列表。API Key 仅用于本次请求，
 * 不落库、不写入日志。</p>
 *
 * @author Copilot
 * @since 2026-12-12
 */
public class ModelDiscoveryRequest {

    /** OpenAI 兼容的 Base URL，如 https://api.openai.com/v1 */
    private String apiUrl;

    /** 明文 API Key，仅用于拉取模型列表 */
    private String apiKey;

    /** 可选：模型类型，用于按类型过滤结果（embedding/reranker/llm/...） */
    private String modelType;

    public String getApiUrl() { return apiUrl; }
    public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    public String getModelType() { return modelType; }
    public void setModelType(String modelType) { this.modelType = modelType; }
}
