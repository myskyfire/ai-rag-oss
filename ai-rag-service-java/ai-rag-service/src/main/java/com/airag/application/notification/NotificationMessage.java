package com.airag.application.notification;

import java.util.ArrayList;
import java.util.List;

/**
 * 通知消息值对象：业务节点只描述"通知谁、什么事"，不感知具体渠道（站内信/邮件）。
 *
 * <p>收件人用内部 Long userId（与 ACL/成员口径一致）；邮件渠道发送时再按 userId 取
 * sys_user.email，占位邮箱（@placeholder.invalid）自动跳过。</p>
 */
public final class NotificationMessage {

    private final List<Long> recipientIds;
    private final String type;
    private final String title;
    private final String content;
    private final String resourceType;
    private final Long resourceId;
    private final String link;

    private NotificationMessage(Builder builder) {
        this.recipientIds = List.copyOf(builder.recipientIds);
        this.type = builder.type;
        this.title = builder.title;
        this.content = builder.content;
        this.resourceType = builder.resourceType;
        this.resourceId = builder.resourceId;
        this.link = builder.link;
    }

    public List<Long> getRecipientIds() { return recipientIds; }
    public String getType() { return type; }
    public String getTitle() { return title; }
    public String getContent() { return content; }
    public String getResourceType() { return resourceType; }
    public Long getResourceId() { return resourceId; }
    public String getLink() { return link; }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final List<Long> recipientIds = new ArrayList<>();
        private String type;
        private String title;
        private String content;
        private String resourceType;
        private Long resourceId;
        private String link;

        public Builder recipient(Long id) {
            if (id != null && !recipientIds.contains(id)) {
                recipientIds.add(id);
            }
            return this;
        }

        public Builder recipients(List<Long> ids) {
            if (ids != null) {
                ids.forEach(this::recipient);
            }
            return this;
        }

        public Builder type(String type) { this.type = type; return this; }
        public Builder title(String title) { this.title = title; return this; }
        public Builder content(String content) { this.content = content; return this; }
        public Builder resourceType(String resourceType) { this.resourceType = resourceType; return this; }
        public Builder resourceId(Long resourceId) { this.resourceId = resourceId; return this; }
        public Builder link(String link) { this.link = link; return this; }

        public NotificationMessage build() { return new NotificationMessage(this); }
    }
}
