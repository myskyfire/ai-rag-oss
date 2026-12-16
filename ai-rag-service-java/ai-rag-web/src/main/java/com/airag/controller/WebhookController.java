package com.airag.controller;

import com.airag.application.webhook.WebhookEvent;
import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.application.webhook.WebhookDeliveryListener;
import com.airag.application.webhook.WebhookSubscriptionService;
import com.airag.application.webhook.WebhookSubscriptionVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.WebhookDeadLetterEntity;
import com.airag.infrastructure.repository.WebhookDeadLetterRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 出站 Webhook 管理接口（事件订阅）。
 *
 * <p>订阅 CRUD / 测试推送 / 死信查询仅管理员可用。</p>
 */
@RestController
@RequestMapping("/rag/webhook")
public class WebhookController {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebhookController.class);

    private final WebhookSubscriptionService service;
    private final WebhookEventPublisher publisher;
    private final WebhookDeliveryListener deliveryListener;
    private final WebhookDeadLetterRepository deadLetterRepository;

    public WebhookController(WebhookSubscriptionService service,
                             WebhookEventPublisher publisher,
                             WebhookDeliveryListener deliveryListener,
                             WebhookDeadLetterRepository deadLetterRepository) {
        this.service = service;
        this.publisher = publisher;
        this.deliveryListener = deliveryListener;
        this.deadLetterRepository = deadLetterRepository;
    }

    private ApiResponse<Object> forbidden() {
        return ApiResponse.fail("403", "仅管理员可管理 Webhook", TraceIdHolder.getOrCreate());
    }

    @GetMapping("/subscriptions")
    public ApiResponse<?> list() {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", service.list());
        data.put("enabled", publisher.isEnabled());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    @PostMapping("/subscriptions")
    public ApiResponse<?> create(@RequestBody WebhookSubscriptionService.Command cmd) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.create(cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    @PutMapping("/subscriptions/{subscriptionId}")
    public ApiResponse<?> update(@PathVariable String subscriptionId,
                                 @RequestBody WebhookSubscriptionService.Command cmd) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.update(subscriptionId, cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    @DeleteMapping("/subscriptions/{subscriptionId}")
    public ApiResponse<?> delete(@PathVariable String subscriptionId) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        boolean ok = service.delete(subscriptionId);
        return ok
            ? ApiResponse.success(Map.of("deleted", true), TraceIdHolder.getOrCreate())
            : ApiResponse.fail("404", "Webhook 订阅不存在", TraceIdHolder.getOrCreate());
    }

    /** 对指定订阅发一条测试事件，验证端点连通性与签名（同步返回结果，不落状态/死信）。 */
    @PostMapping("/subscriptions/{subscriptionId}/test")
    public ApiResponse<?> test(@PathVariable String subscriptionId) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        var target = service.targetById(subscriptionId);
        if (target == null) {
            return ApiResponse.fail("404", "Webhook 订阅不存在", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> result = deliveryListener.testDeliver(target);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 投递死信列表。 */
    @GetMapping("/dead-letters")
    public ApiResponse<?> deadLetters(@RequestParam(defaultValue = "50") int size) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        List<WebhookDeadLetterEntity> list = deadLetterRepository.findRecent(size);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", list);
        data.put("total", list.size());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 支持的事件类型清单（前端下拉）。 */
    @GetMapping("/event-types")
    public ApiResponse<?> eventTypes() {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        return ApiResponse.success(java.util.List.of(
                WebhookEvent.ITEM_INGESTED, WebhookEvent.ITEM_FAILED,
                WebhookEvent.REVIEW_APPROVED, WebhookEvent.TASK_DEAD_LETTER),
                TraceIdHolder.getOrCreate());
    }
}
