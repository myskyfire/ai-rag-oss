package com.airag.domain.datasource.vo;

public class DataSourceVO {

    private Long id;
    private String sourceName;
    private String sourceType;
    private Long kbId;
    private String configJson;
    private String syncMode;
    private Integer refreshIntervalSec;
    private String lastSyncAt;
    private String status;

    public DataSourceVO() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSourceName() { return sourceName; }
    public void setSourceName(String sourceName) { this.sourceName = sourceName; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getConfigJson() { return configJson; }
    public void setConfigJson(String configJson) { this.configJson = configJson; }
    public String getSyncMode() { return syncMode; }
    public void setSyncMode(String syncMode) { this.syncMode = syncMode; }
    public Integer getRefreshIntervalSec() { return refreshIntervalSec; }
    public void setRefreshIntervalSec(Integer refreshIntervalSec) { this.refreshIntervalSec = refreshIntervalSec; }
    public String getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(String lastSyncAt) { this.lastSyncAt = lastSyncAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
