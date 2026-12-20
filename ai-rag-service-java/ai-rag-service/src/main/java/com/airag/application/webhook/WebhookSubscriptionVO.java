package com.airag.application.webhook;

import com.airag.infrastructure.entity.WebhookSubscriptionEntity;
import java.time.LocalDateTime;

/** 出站 Webhook 订阅视图对象（不回显签名密钥明文）。 */
public class WebhookSubscriptionVO {

    private String subscriptionId;
    /** 所属团队ID；null=平台级全局订阅。 */
    private Long teamId;
    private String name;
    private String url;
    private String eventTypes;
    private boolean secretConfigured;
    private Integer isActive;
    private Integer maxAttempts;
    private String lastStatus;
    private String lastError;
    private LocalDateTime lastDeliveredAt;
    private LocalDateTime createdAt;

    public static WebhookSubscriptionVO from(WebhookSubscriptionEntity e, boolean secretConfigured) {
        WebhookSubscriptionVO vo = new WebhookSubscriptionVO();
        vo.subscriptionId = e.getSubscriptionId();
        vo.teamId = e.getTeamId();
        vo.name = e.getName();
        vo.url = e.getUrl();
        vo.eventTypes = e.getEventTypes();
        vo.secretConfigured = secretConfigured;
        vo.isActive = e.getIsActive();
        vo.maxAttempts = e.getMaxAttempts();
        vo.lastStatus = e.getLastStatus();
        vo.lastError = e.getLastError();
        vo.lastDeliveredAt = e.getLastDeliveredAt();
        vo.createdAt = e.getCreatedAt();
        return vo;
    }

    public String getSubscriptionId() { return subscriptionId; }
    public Long getTeamId() { return teamId; }
    public String getName() { return name; }
    public String getUrl() { return url; }
    public String getEventTypes() { return eventTypes; }
    public boolean isSecretConfigured() { return secretConfigured; }
    public Integer getIsActive() { return isActive; }
    public Integer getMaxAttempts() { return maxAttempts; }
    public String getLastStatus() { return lastStatus; }
    public String getLastError() { return lastError; }
    public LocalDateTime getLastDeliveredAt() { return lastDeliveredAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
