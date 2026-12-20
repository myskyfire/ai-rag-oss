package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Milvus 向量库配置（检索侧，REST API v2）。
 */
@ConfigurationProperties(prefix = "rag.milvus")
public class MilvusProperties {

    private String url = "http://127.0.0.1:19530";
    private String collection = "rag-chunk";
    private int vectorSize = 3072;
    private String metricType = "COSINE";
    private boolean enabled = true;
    private int timeoutMs = 5000;
    private String apiKey;

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }

    public int getVectorSize() { return vectorSize; }
    public void setVectorSize(int vectorSize) { this.vectorSize = vectorSize; }

    public String getMetricType() { return metricType; }
    public void setMetricType(String metricType) { this.metricType = metricType; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
}
