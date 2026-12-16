package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 索引副本补偿记录实体。
 *
 * <p>对应表 {@code kb_replica_compensation}，用于记录 Qdrant / OpenSearch / Neo4j
 * 任一副本在删除或写入时失败但未被即时补偿的数据，由定时对账调度器兜底重放。</p>
 */
@TableName("kb_replica_compensation")
public class ReplicaCompensationEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long itemId;
    private Long kbId;
    private String chunkIds;
    private String replicaType;
    private String reason;
    private String taskCode;
    private String status;
    private String resolveStrategy;
    private Integer retryCount;
    private Integer maxRetryCount;
    private LocalDateTime nextRetryTime;
    private LocalDateTime resolvedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getChunkIds() { return chunkIds; }
    public void setChunkIds(String chunkIds) { this.chunkIds = chunkIds; }
    public String getReplicaType() { return replicaType; }
    public void setReplicaType(String replicaType) { this.replicaType = replicaType; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getResolveStrategy() { return resolveStrategy; }
    public void setResolveStrategy(String resolveStrategy) { this.resolveStrategy = resolveStrategy; }
    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }
    public Integer getMaxRetryCount() { return maxRetryCount; }
    public void setMaxRetryCount(Integer maxRetryCount) { this.maxRetryCount = maxRetryCount; }
    public LocalDateTime getNextRetryTime() { return nextRetryTime; }
    public void setNextRetryTime(LocalDateTime nextRetryTime) { this.nextRetryTime = nextRetryTime; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(LocalDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
