package com.airag.domain.datasource.dto;

/**
 * 更新数据源命令对象。
 *
 * @author Copilot
 * @since 2026-06-24
 */
public class UpdateDataSourceCommand {

    private String sourceName;
    private String syncMode;
    /** 定时同步间隔（秒），syncMode=schedule 时必填。 */
    private Integer refreshIntervalSec;
    private String configJson;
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
