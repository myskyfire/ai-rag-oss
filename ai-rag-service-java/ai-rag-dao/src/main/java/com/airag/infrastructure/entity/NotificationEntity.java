package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** 站内通知，对应 kb_notification 表。审批链路事件以站内信形式送达收件人。 */
@TableName("kb_notification")
public class NotificationEntity {

    /** 通知类型常量。 */
    public static final String TYPE_REVIEW_SUBMITTED = "review_submitted";
    public static final String TYPE_REVIEW_APPROVED = "review_approved";
    public static final String TYPE_REVIEW_REJECTED = "review_rejected";
    public static final String TYPE_REVIEW_DELETE_REQUESTED = "review_delete_requested";
    /** 知识维护工单（查询懒触发）：新鲜度到期/临近到期/内容冲突，通知文档负责人。 */
    public static final String TYPE_KNOWLEDGE_STALE = "knowledge_stale";
    public static final String TYPE_KNOWLEDGE_AGING = "knowledge_aging";
    public static final String TYPE_KNOWLEDGE_CONFLICT = "knowledge_conflict";
    public static final String TYPE_KNOWLEDGE_INCORRECT = "knowledge_incorrect";
    public static final String TYPE_KNOWLEDGE_UNSAFE = "knowledge_unsafe";

    /** 团队存储额度扩容申请：提交通知平台管理员 / 结果通知申请人。 */
    public static final String TYPE_QUOTA_REQUEST_SUBMITTED = "quota_request_submitted";
    public static final String TYPE_QUOTA_REQUEST_APPROVED = "quota_request_approved";
    public static final String TYPE_QUOTA_REQUEST_REJECTED = "quota_request_rejected";

    /** 关联资源类型常量。 */
    public static final String RESOURCE_ITEM = "item";
    public static final String RESOURCE_FAQ = "faq";
    public static final String RESOURCE_QUOTA_REQUEST = "quota_request";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long recipientId;
    private String type;
    private String title;
    private String content;
    private String resourceType;
    private Long resourceId;
    private String link;
    private Integer isRead;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRecipientId() { return recipientId; }
    public void setRecipientId(Long recipientId) { this.recipientId = recipientId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public Long getResourceId() { return resourceId; }
    public void setResourceId(Long resourceId) { this.resourceId = resourceId; }
    public String getLink() { return link; }
    public void setLink(String link) { this.link = link; }
    public Integer getIsRead() { return isRead; }
    public void setIsRead(Integer isRead) { this.isRead = isRead; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
