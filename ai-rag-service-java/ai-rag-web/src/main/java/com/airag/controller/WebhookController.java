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
 * 出站 Webhook 管理接口（事件订阅，团队级数据隔离）。
 *
 * <p>订阅 CRUD / 测试推送 / 死信查询仅团队管理员可用，且仅能管理本团队订阅
 * （平台 admin 可跨团队）。管理面按 team_id 隔离；事件投递仍按 event_types
 * 全局匹配所有启用订阅，不受团队过滤影响。</p>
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

    /** 当前管理作用域团队：平台 admin 为 null（跨团队），团队管理员为本团队。 */
    private Long scopeTeamId() {
        if (PermissionHelper.isPlatformAdmin()) {
            return null;
        }
        return PermissionHelper.getCurrentUserTeamId();
    }

    @GetMapping("/subscriptions")
    public ApiResponse<?> list() {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", service.list(scopeTeamId()));
        data.put("enabled", publisher.isEnabled());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    @PostMapping("/subscriptions")
    public ApiResponse<?> create(@RequestBody WebhookSubscriptionService.Command cmd) {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.create(scopeTeamId(), cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    @PutMapping("/subscriptions/{subscriptionId}")
    public ApiResponse<?> update(@PathVariable String subscriptionId,
                                 @RequestBody WebhookSubscriptionService.Command cmd) {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.update(scopeTeamId(), subscriptionId, cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    @DeleteMapping("/subscriptions/{subscriptionId}")
    public ApiResponse<?> delete(@PathVariable String subscriptionId) {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        boolean ok = service.delete(scopeTeamId(), subscriptionId);
        return ok
            ? ApiResponse.success(Map.of("deleted", true), TraceIdHolder.getOrCreate())
            : ApiResponse.fail("404", "Webhook 订阅不存在或无权访问", TraceIdHolder.getOrCreate());
    }

    /** 对指定订阅发一条测试事件，验证端点连通性与签名（同步返回结果，不落状态/死信）。 */
    @PostMapping("/subscriptions/{subscriptionId}/test")
    public ApiResponse<?> test(@PathVariable String subscriptionId) {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        var target = service.targetById(scopeTeamId(), subscriptionId);
        if (target == null) {
            return ApiResponse.fail("404", "Webhook 订阅不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> result = deliveryListener.testDeliver(target);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 投递死信列表。 */
    @GetMapping("/dead-letters")
    public ApiResponse<?> deadLetters(@RequestParam(defaultValue = "50") int size) {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        List<WebhookDeadLetterEntity> list = deadLetterRepository.findRecentByTeam(size, scopeTeamId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", list);
        data.put("total", list.size());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 支持的事件类型清单（前端下拉）。 */
    @GetMapping("/event-types")
    public ApiResponse<?> eventTypes() {
        if (!PermissionHelper.isTeamAdmin()) {
            return forbidden();
        }
        return ApiResponse.success(java.util.List.of(
                WebhookEvent.ITEM_INGESTED, WebhookEvent.ITEM_FAILED,
                WebhookEvent.REVIEW_APPROVED, WebhookEvent.TASK_DEAD_LETTER),
                TraceIdHolder.getOrCreate());
    }
}
