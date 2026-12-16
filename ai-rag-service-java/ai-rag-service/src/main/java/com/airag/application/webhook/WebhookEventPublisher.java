package com.airag.application.webhook;

import com.airag.common.trace.TraceIdHolder;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 出站 Webhook 事件发布门面。
 *
 * <p>业务节点只依赖本门面的 {@link #publish(String, Map)}，不感知事件总线细节。
 * 设计遵循"旁路失败不阻断主流程"：总开关关闭时 no-op；publish 内部任何异常都吞掉并记日志，
 * 绝不把 Webhook 故障传导给入库/审核/任务主链路。</p>
 *
 * <p>事件经 Spring {@link ApplicationEventPublisher} 同步投递给监听器，
 * 真正的 HTTP 推送在监听器内异步执行（{@link WebhookDeliveryListener}）。</p>
 */
@Component
public class WebhookEventPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebhookEventPublisher.class);

    private final ApplicationEventPublisher applicationEventPublisher;

    @Value("${rag.webhook.enabled:false}")
    private boolean enabled;

    public WebhookEventPublisher(ApplicationEventPublisher applicationEventPublisher) {
        this.applicationEventPublisher = applicationEventPublisher;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 发布事件；总开关关闭或任何异常时静默降级。 */
    public void publish(String type, Map<String, Object> payload) {
        if (!enabled) {
            return;
        }
        try {
            WebhookEvent event = new WebhookEvent(type, payload);
            applicationEventPublisher.publishEvent(event);
        } catch (Exception e) {
            LOGGER.warn("【Webhook】事件发布失败（已降级）| type={} | msg={}", type, e.getMessage());
        }
    }

    /** 便捷方法：带 traceId 的事件发布，便于外部系统串联链路。 */
    public void publishWithTrace(String type, Map<String, Object> payload) {
        if (!enabled) {
            return;
        }
        try {
            Map<String, Object> enriched = new java.util.LinkedHashMap<>(payload == null ? Map.of() : payload);
            enriched.putIfAbsent("traceId", TraceIdHolder.getOrCreate());
            applicationEventPublisher.publishEvent(new WebhookEvent(type, enriched));
        } catch (Exception e) {
            LOGGER.warn("【Webhook】事件发布失败（已降级）| type={} | msg={}", type, e.getMessage());
        }
    }
}
