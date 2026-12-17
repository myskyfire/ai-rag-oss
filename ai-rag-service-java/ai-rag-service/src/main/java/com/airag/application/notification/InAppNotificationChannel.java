package com.airag.application.notification;

import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.repository.NotificationRepository;
import org.springframework.stereotype.Component;

/** 站内信渠道：写入 kb_notification，供消息中心/铃铛读取。默认常开。 */
@Component
public class InAppNotificationChannel implements NotificationChannel {

    private final NotificationRepository repository;

    public InAppNotificationChannel(NotificationRepository repository) {
        this.repository = repository;
    }

    @Override
    public String name() { return "inapp"; }

    @Override
    public boolean isEnabled() { return true; }

    @Override
    public void deliver(NotificationMessage message, Long recipientId) {
        NotificationEntity entity = new NotificationEntity();
        entity.setRecipientId(recipientId);
        entity.setType(message.getType());
        entity.setTitle(truncate(message.getTitle(), 255));
        entity.setContent(truncate(message.getContent(), 1024));
        entity.setResourceType(message.getResourceType());
        entity.setResourceId(message.getResourceId());
        entity.setLink(truncate(message.getLink(), 512));
        repository.save(entity);
    }

    private static String truncate(String value, int max) {
        return value != null && value.length() > max ? value.substring(0, max) : value;
    }
}
