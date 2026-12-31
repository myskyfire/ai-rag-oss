package com.airag.controller.request;

/**
 * 更新数据源请求体。
 *
 * @author Copilot
 * @since 2026-06-24
 */
public class UpdateDataSourceRequest {

    private String sourceName;

    /** 同步模式：manual / schedule */
    private String syncMode;

    /** 定时同步间隔（秒），schedule 模式下必填，范围 60~2592000 */
    private Integer refreshIntervalSec;

    /** JSON 格式的连接配置 */
    private String configJson;

    /** 数据源状态：active / disabled */
    private String status;
    private String docId;
    private String docUrl;
    private String appId;
    private String appSecret;

    public String getSourceName() {
        return sourceName;
    }

    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public String getSyncMode() {
        return syncMode;
    }

    public void setSyncMode(String syncMode) {
        this.syncMode = syncMode;
    }

    public Integer getRefreshIntervalSec() { return refreshIntervalSec; }
    public void setRefreshIntervalSec(Integer refreshIntervalSec) { this.refreshIntervalSec = refreshIntervalSec; }

    public String getConfigJson() {
        return configJson;
    }

    public void setConfigJson(String configJson) {
        this.configJson = configJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
    public String getDocId() { return docId; }
    public void setDocId(String docId) { this.docId = docId; }
    public String getDocUrl() { return docUrl; }
    public void setDocUrl(String docUrl) { this.docUrl = docUrl; }
    public String getAppId() { return appId; }
    public void setAppId(String appId) { this.appId = appId; }
    public String getAppSecret() { return appSecret; }
    public void setAppSecret(String appSecret) { this.appSecret = appSecret; }
}
