package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Python 服务调用配置。
 *
 * @author Copilot
 * @since 2026-06-23
 */
@ConfigurationProperties(prefix = "rag.python")
public class PythonServiceProperties {

    /**
     * Python 服务基础地址。
     */
    private String baseUrl;

    /**
     * 连接超时时间，单位毫秒。
     */
    private Integer connectTimeoutMs = 1000;

    /**
     * 读取超时时间，单位毫秒。
     */
    private Integer readTimeoutMs = 1000;

    /**
     * Java 调用方标识。
     */
    private String caller = "java-control-plane";

    /**
     * 多模态 LLM 配置（可选，用于图片 OCR 后的语义描述增强）。
     *
     * @deprecated 已由 kb_model 表统一管理，此处仅作兜底。
     *             运行时优先从 KB ext_attrs.multimodalModel → kb_model 查表解析；
     *             未配置时回退到此处的 yml 配置。
     */
    @Deprecated
    private MultimodalConfig multimodal = new MultimodalConfig();

    /**
     * 多模态 Embedding 配置（可选，用于图片向量化，与文本 Embedding 共享向量空间）。
     *
     * @deprecated 已由 kb_model 表统一管理，此处仅作兜底。
     *             运行时优先从 KB ext_attrs.multimodalEmbeddingModel → kb_model 查表解析；
     *             未配置时回退到 ext_attrs.multimodalModel（同模型做 description + embedding）；
     *             再未配置时回退到此处的 yml 配置。
     */
    @Deprecated
    private MultimodalEmbeddingConfig multimodalEmbedding = new MultimodalEmbeddingConfig();

    public static class MultimodalEmbeddingConfig {
        /** 是否启用多模态 Embedding，默认关闭 */
        private boolean enabled = false;
        /** 多模态 Embedding 模型名称 */
        private String model;
        /** 多模态 Embedding API 地址 */
        private String apiUrl;
        /** API Key 引用名（由 ApiKeyResolver 解析） */
        private String apiKeyRef;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getApiUrl() { return apiUrl; }
        public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }
        public String getApiKeyRef() { return apiKeyRef; }
        public void setApiKeyRef(String apiKeyRef) { this.apiKeyRef = apiKeyRef; }
    }

    public static class MultimodalConfig {
        /** 是否启用多模态 LLM，默认关闭 */
        private boolean enabled = false;
        /** 多模态模型名称 */
        private String model;
        /** 多模态 LLM API 地址 */
        private String apiUrl;
        /** API Key 引用名（由 ApiKeyResolver 解析） */
        private String apiKeyRef;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getApiUrl() { return apiUrl; }
        public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }
        public String getApiKeyRef() { return apiKeyRef; }
        public void setApiKeyRef(String apiKeyRef) { this.apiKeyRef = apiKeyRef; }
    }

    public MultimodalConfig getMultimodal() { return multimodal; }
    public void setMultimodal(MultimodalConfig multimodal) { this.multimodal = multimodal; }

    public MultimodalEmbeddingConfig getMultimodalEmbedding() { return multimodalEmbedding; }
    public void setMultimodalEmbedding(MultimodalEmbeddingConfig multimodalEmbedding) { this.multimodalEmbedding = multimodalEmbedding; }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public Integer getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(Integer connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public Integer getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(Integer readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public String getCaller() {
        return caller;
    }

    public void setCaller(String caller) {
        this.caller = caller;
    }
}