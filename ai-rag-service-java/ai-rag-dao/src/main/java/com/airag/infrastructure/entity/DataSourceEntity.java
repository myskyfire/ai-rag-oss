package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.airag.domain.enums.SourceType;

@TableName("kb_data_source")
public class DataSourceEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String sourceName;
    /**
     * 连接器类型 code（开放字符串，不再限定内置枚举）：内置 feishu/confluence/url_import，
     * 也允许扩展连接器自定义 type（如 my_source），同步/检索链路按字符串透传。
     */
    private String sourceType;
    private Long kbId;
    private String configJson;
    private String syncMode;
    /** 定时同步间隔（秒）；NULL 表示仅手动触发。 */
    private Integer refreshIntervalSec;
    private String lastSyncAt;
    private String status;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSourceName() { return sourceName; }
    public void setSourceName(String sourceName) { this.sourceName = sourceName; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    /** 兼容旧调用：允许仍以枚举赋值。 */
    public void setSourceType(SourceType sourceType) {
        this.sourceType = sourceType == null ? null : sourceType.getCode();
    }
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
