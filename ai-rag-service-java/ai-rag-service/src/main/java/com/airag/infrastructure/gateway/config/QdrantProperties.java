package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Qdrant 向量库配置。
 */
@ConfigurationProperties(prefix = "rag.qdrant")
public class QdrantProperties {

    private String url = "http://127.0.0.1:6333";
    private String collection = "rag-chunk";
    private int vectorSize = 3072;
    private boolean enabled = false;
    private int timeoutMs = 5000;
    /**
     * Qdrant API Key，用于访问向量库认证。
     */
    private String apiKey;

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }

    public int getVectorSize() { return vectorSize; }
    public void setVectorSize(int vectorSize) { this.vectorSize = vectorSize; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

    /**
     * 获取 API Key。
     *
     * @return API Key
     */
    public String getApiKey() { return apiKey; }

    /**
     * 设置 API Key。
     *
     * @param apiKey API Key
     */
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
}
