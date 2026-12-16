package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 声明式关系同步的审计记录。每一次同步请求都有独立记录，不表示异步任务。
 */
@TableName("kb_relationship_sync_history")
public class RelationshipSyncHistoryEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long sourceId;
    private Long kbId;
    private String sourceNamespace;
    private String sourceRef;
    private String version;
    private String runId;
    private String traceId;
    private String operationStatus;
    private Integer entityCount;
    private Integer relationCount;
    private Integer anchoredEntities;
    private Integer unanchoredEntities;
    private Integer deletedRelations;
    private Integer deletedEntities;
    private String errorSummary;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getSourceId() { return sourceId; }
    public void setSourceId(Long sourceId) { this.sourceId = sourceId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceNamespace() { return sourceNamespace; }
    public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getOperationStatus() { return operationStatus; }
    public void setOperationStatus(String operationStatus) { this.operationStatus = operationStatus; }
    public Integer getEntityCount() { return entityCount; }
    public void setEntityCount(Integer entityCount) { this.entityCount = entityCount; }
    public Integer getRelationCount() { return relationCount; }
    public void setRelationCount(Integer relationCount) { this.relationCount = relationCount; }
    public Integer getAnchoredEntities() { return anchoredEntities; }
    public void setAnchoredEntities(Integer anchoredEntities) { this.anchoredEntities = anchoredEntities; }
    public Integer getUnanchoredEntities() { return unanchoredEntities; }
    public void setUnanchoredEntities(Integer unanchoredEntities) { this.unanchoredEntities = unanchoredEntities; }
    public Integer getDeletedRelations() { return deletedRelations; }
    public void setDeletedRelations(Integer deletedRelations) { this.deletedRelations = deletedRelations; }
    public Integer getDeletedEntities() { return deletedEntities; }
    public void setDeletedEntities(Integer deletedEntities) { this.deletedEntities = deletedEntities; }
    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
