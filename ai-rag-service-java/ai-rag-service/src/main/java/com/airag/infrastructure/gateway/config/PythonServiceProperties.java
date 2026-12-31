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