package com.airag.application.webhook;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 出站 Webhook 事件（应用内事件对象）。
 *
 * <p>事件载体保持简单与不可变：业务节点只描述"发生了什么"，
 * 由 {@link WebhookDeliveryListener} 异步分发到匹配的订阅端点。</p>
 */
public final class WebhookEvent {

    /** 支持的事件类型常量（与订阅表 event_types 取值一致）。 */
    public static final String ITEM_INGESTED = "item.ingested";
    public static final String ITEM_FAILED = "item.failed";
    public static final String REVIEW_APPROVED = "review.approved";
    public static final String TASK_DEAD_LETTER = "task.dead_letter";

    private final String eventId;
    private final String type;
    private final Map<String, Object> payload;
    private final Instant occurredAt;

    public WebhookEvent(String type, Map<String, Object> payload) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("event type 不能为空");
        }
        this.eventId = UUID.randomUUID().toString();
        this.type = type;
        this.payload = payload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload);
        this.occurredAt = Instant.now();
    }

    public String getEventId() { return eventId; }
    public String getType() { return type; }
    public Map<String, Object> getPayload() { return payload; }
    public Instant getOccurredAt() { return occurredAt; }
}
