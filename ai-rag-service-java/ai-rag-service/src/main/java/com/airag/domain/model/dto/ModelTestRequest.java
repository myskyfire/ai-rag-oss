package com.airag.domain.model.dto;

/**
 * 模型连通性测试请求（保存前用临时参数测试）。
 *
 * <p>与 {@link ModelDiscoveryRequest} 类似：用户在模型配置弹窗里填写完
 * Base URL、模型编码与密钥后，可在【保存前】发起一次真实调用，验证模型是否可用。
 * 这样"添加模型"的各个入口无需先落库即可自证可用性。</p>
 *
 * <p>安全约束：{@code apiKey} 为明文，仅用于本次 HTTP 请求，不落库、不写入日志。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
public class ModelTestRequest {

    /** 模型类型（llm / embedding / reranker / file_processing ...），用于分派对应测试器 */
    private String modelType;

    /** 模型编码，如 gpt-4o / text-embedding-3-small */
    private String modelCode;

    /** OpenAI 兼容的 API 地址，如 https://api.openai.com/v1 */
    private String apiUrl;

    /** 明文 API Key，仅用于本次测试，不落库 */
    private String apiKey;

    /** 可选：最大 token 数（部分模型测试用到） */
    private Integer maxTokens;

    /** 可选：扩展配置 JSON 字符串 */
    private String extConfig;

    /** 可选：向量维度（embedding 类模型） */
    private Integer defaultDimension;

    public String getModelType() { return modelType; }
    public void setModelType(String modelType) { this.modelType = modelType; }

    public String getModelCode() { return modelCode; }
    public void setModelCode(String modelCode) { this.modelCode = modelCode; }

    public String getApiUrl() { return apiUrl; }
    public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    public Integer getMaxTokens() { return maxTokens; }
    public void setMaxTokens(Integer maxTokens) { this.maxTokens = maxTokens; }

    public String getExtConfig() { return extConfig; }
    public void setExtConfig(String extConfig) { this.extConfig = extConfig; }

    public Integer getDefaultDimension() { return defaultDimension; }
    public void setDefaultDimension(Integer defaultDimension) { this.defaultDimension = defaultDimension; }
}
