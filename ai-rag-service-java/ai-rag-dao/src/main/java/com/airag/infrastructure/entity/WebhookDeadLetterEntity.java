package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** Webhook 投递死信：重试耗尽后留存事件载荷，供运营下钻与手动重放。 */
@TableName("webhook_delivery_dead_letter")
public class WebhookDeadLetterEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String deadLetterId;
    private String subscriptionId;
    /** 所属团队ID（冗余自订阅，便于按团队过滤死信）。 */
    private Long teamId;
    private String eventId;
    private String eventType;
    private String url;
    private Integer attempts;
    private String lastError;
    /** 事件载荷 JSON 快照（脱敏后） */
    private String payloadJson;
    private Integer replayed;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getDeadLetterId() { return deadLetterId; }
    public void setDeadLetterId(String deadLetterId) { this.deadLetterId = deadLetterId; }
    public String getSubscriptionId() { return subscriptionId; }
    public void setSubscriptionId(String subscriptionId) { this.subscriptionId = subscriptionId; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String payloadJson) { this.payloadJson = payloadJson; }
    public Integer getReplayed() { return replayed; }
    public void setReplayed(Integer replayed) { this.replayed = replayed; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
