package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 出站 Webhook 订阅实体。
 *
 * <p>管理员配置"哪些事件推到哪个端点"。密钥落库前 AES-GCM 加密（ENC: 前缀），
 * 明文不落库、查询不回显。</p>
 */
@TableName("webhook_subscription")
public class WebhookSubscriptionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String subscriptionId;
    /** 所属团队ID；NULL=平台级全局订阅（兼容历史数据）。 */
    private Long teamId;
    private String name;
    /** 目标端点（http/https） */
    private String url;
    /** 订阅事件类型，逗号分隔：item.ingested,review.approved,...；* 表示全部 */
    private String eventTypes;
    /** HMAC 签名密钥密文（ENC: 前缀）；留空则不签名 */
    private String secretCipher;
    private Integer isActive;
    /** 最多投递次数（含首次），失败后落死信 */
    private Integer maxAttempts;
    private String lastStatus;
    private String lastError;
    private LocalDateTime lastDeliveredAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getSubscriptionId() { return subscriptionId; }
    public void setSubscriptionId(String subscriptionId) { this.subscriptionId = subscriptionId; }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getEventTypes() { return eventTypes; }
    public void setEventTypes(String eventTypes) { this.eventTypes = eventTypes; }

    public String getSecretCipher() { return secretCipher; }
    public void setSecretCipher(String secretCipher) { this.secretCipher = secretCipher; }

    public Integer getIsActive() { return isActive; }
    public void setIsActive(Integer isActive) { this.isActive = isActive; }

    public Integer getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(Integer maxAttempts) { this.maxAttempts = maxAttempts; }

    public String getLastStatus() { return lastStatus; }
    public void setLastStatus(String lastStatus) { this.lastStatus = lastStatus; }

    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }

    public LocalDateTime getLastDeliveredAt() { return lastDeliveredAt; }
    public void setLastDeliveredAt(LocalDateTime lastDeliveredAt) { this.lastDeliveredAt = lastDeliveredAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
