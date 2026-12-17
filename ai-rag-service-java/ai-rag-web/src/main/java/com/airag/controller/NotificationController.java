package com.airag.controller;

import com.airag.application.notification.NotificationUseCase;
import com.airag.application.notification.NotificationVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 站内通知接口：消息中心列表/未读数/标记已读，按当前登录用户隔离。 */
@RestController
@RequestMapping("/rag/notifications")
public class NotificationController {

    private final NotificationUseCase useCase;

    public NotificationController(NotificationUseCase useCase) {
        this.useCase = useCase;
    }

    /** 通知列表，可按未读过滤。 */
    @GetMapping
    public ApiResponse<PageVO<NotificationVO>> list(
            @RequestParam(required = false) Boolean unreadOnly,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.success(useCase.list(unreadOnly, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /** 未读条数（铃铛角标）。 */
    @GetMapping("/unread-count")
    public ApiResponse<Long> unreadCount() {
        return ApiResponse.success(useCase.unreadCount(), TraceIdHolder.getOrCreate());
    }

    /** 标记单条已读。 */
    @PostMapping("/{notificationId}/read")
    public ApiResponse<Integer> markRead(@PathVariable Long notificationId) {
        return ApiResponse.success(useCase.markRead(notificationId), TraceIdHolder.getOrCreate());
    }

    /** 全部标记已读。 */
    @PostMapping("/read-all")
    public ApiResponse<Integer> markAllRead() {
        return ApiResponse.success(useCase.markAllRead(), TraceIdHolder.getOrCreate());
    }
}
