package com.airag.application.notification;

import com.airag.infrastructure.entity.NotificationEntity;
import java.time.LocalDateTime;

/** 站内通知展示 VO。 */
public class NotificationVO {

    private Long id;
    private String type;
    private String title;
    private String content;
    private String resourceType;
    private Long resourceId;
    private String link;
    private Integer isRead;
    private LocalDateTime createdAt;

    public static NotificationVO from(NotificationEntity e) {
        NotificationVO vo = new NotificationVO();
        vo.id = e.getId();
        vo.type = e.getType();
        vo.title = e.getTitle();
        vo.content = e.getContent();
        vo.resourceType = e.getResourceType();
        vo.resourceId = e.getResourceId();
        vo.link = e.getLink();
        vo.isRead = e.getIsRead();
        vo.createdAt = e.getCreatedAt();
        return vo;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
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
