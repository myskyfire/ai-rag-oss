package com.airag.controller.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 新增数据源请求体。
 *
 * @author Copilot
 * @since 2026-06-24
 */
public class CreateDataSourceRequest {

    @NotNull
    @Size(min = 1, max = 128)
    private String sourceName;

    @NotNull
    @Size(min = 1, max = 32)
    private String sourceType;

    private Long kbId;

    /** 同步模式：manual / schedule */
    private String syncMode;

    /** 定时同步间隔（秒），schedule 模式下必填，范围 60~2592000 */
    private Integer refreshIntervalSec;

    /** JSON 格式的连接配置，如飞书 appId/spaceId 等 */
    private String configJson;
    /** 飞书 Docx 文档 token，或在 docUrl 中提供。 */
    private String docId;
    /** 飞书 Docx 文档 URL。 */
    private String docUrl;
    /** 飞书应用 App ID；仅写入，不会在查询接口返回。 */
    private String appId;
    /** 飞书应用 App Secret；仅写入，不会在查询接口返回。 */
    private String appSecret;

    public String getSourceName() {
        return sourceName;
    }

    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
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

    public String getDocId() { return docId; }
    public void setDocId(String docId) { this.docId = docId; }
    public String getDocUrl() { return docUrl; }
    public void setDocUrl(String docUrl) { this.docUrl = docUrl; }
    public String getAppId() { return appId; }
    public void setAppId(String appId) { this.appId = appId; }
    public String getAppSecret() { return appSecret; }
    public void setAppSecret(String appSecret) { this.appSecret = appSecret; }
}
