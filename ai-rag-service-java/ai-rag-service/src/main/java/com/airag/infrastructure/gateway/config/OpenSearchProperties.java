package com.airag.infrastructure.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OpenSearch 配置属性。
 *
 * @author Copilot
 * @since 2026-06-23
 */
@ConfigurationProperties(prefix = "rag.opensearch")
public class OpenSearchProperties {

    /** OpenSearch 主机 */
    private String host = "127.0.0.1";

    /** OpenSearch 端口 */
    private int port = 9200;

    /** 是否启用 SSL */
    private boolean useSsl = false;

    /** 用户名 */
    private String username = "";

    /** 密码 */
    private String password = "";

    /** chunk 索引名 */
    private String chunkIndex = "rag-chunk";

    /** item 索引名 */
    private String itemIndex = "rag-item";

    /** 是否启用 */
    private boolean enabled = false;

    // ---- 客户端调优参数 ----

    /** 默认返回条数 */
    private int defaultLimit = 10;

    /** 搜索超时（秒） */
    private long searchTimeoutSeconds = 3;

    /** HTTP 连接超时（毫秒） */
    private int httpConnectTimeoutMs = 5000;

    /** HTTP Socket 超时（毫秒） */
    private int httpSocketTimeoutMs = 5000;

    /** IO 线程数 */
    private int ioThreadCount = 4;

    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public boolean isUseSsl() { return useSsl; }
    public void setUseSsl(boolean useSsl) { this.useSsl = useSsl; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(String chunkIndex) { this.chunkIndex = chunkIndex; }
    public String getItemIndex() { return itemIndex; }
    public void setItemIndex(String itemIndex) { this.itemIndex = itemIndex; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getDefaultLimit() { return defaultLimit; }
    public void setDefaultLimit(int defaultLimit) { this.defaultLimit = defaultLimit; }
    public long getSearchTimeoutSeconds() { return searchTimeoutSeconds; }
    public void setSearchTimeoutSeconds(long searchTimeoutSeconds) { this.searchTimeoutSeconds = searchTimeoutSeconds; }
    public int getHttpConnectTimeoutMs() { return httpConnectTimeoutMs; }
    public void setHttpConnectTimeoutMs(int httpConnectTimeoutMs) { this.httpConnectTimeoutMs = httpConnectTimeoutMs; }
    public int getHttpSocketTimeoutMs() { return httpSocketTimeoutMs; }
    public void setHttpSocketTimeoutMs(int httpSocketTimeoutMs) { this.httpSocketTimeoutMs = httpSocketTimeoutMs; }
    public int getIoThreadCount() { return ioThreadCount; }
    public void setIoThreadCount(int ioThreadCount) { this.ioThreadCount = ioThreadCount; }
}
