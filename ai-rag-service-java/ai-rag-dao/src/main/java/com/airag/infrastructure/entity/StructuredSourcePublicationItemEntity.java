package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 结构化发布实体与异步正文任务的可恢复关联。
 *
 * <p>每条记录保存投影实体身份、服务端派生的稳定 sourceRef、创建出的知识条目与任务号，
 * 用于在任务回调中聚合正文状态，并为后续 scoped 图补锚提供可靠关联。</p>
 */
@TableName("kb_structured_source_publication_item")
public class StructuredSourcePublicationItemEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long publicationId;
    private String externalId;
    private String externalType;
    private String entitySourceRef;
    private Long itemId;
    private String taskCode;
    private String taskStatus;
    private String bodyStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPublicationId() { return publicationId; }
    public void setPublicationId(Long publicationId) { this.publicationId = publicationId; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public String getExternalType() { return externalType; }
    public void setExternalType(String externalType) { this.externalType = externalType; }
    public String getEntitySourceRef() { return entitySourceRef; }
    public void setEntitySourceRef(String entitySourceRef) { this.entitySourceRef = entitySourceRef; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
    public String getBodyStatus() { return bodyStatus; }
    public void setBodyStatus(String bodyStatus) { this.bodyStatus = bodyStatus; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
