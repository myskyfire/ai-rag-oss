package com.airag.controller;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识生命周期审批流接口（P1-7）。
 *
 * <p>单级审批：draft→in_review→published，另支持 deprecate/archive/restore。
 * 需服务端 {@code rag.review.enabled=true} 启用；默认关闭时所有操作返回明确提示。</p>
 */
@RestController
@RequestMapping("/rag/review")
public class LifecycleReviewController {

    private final LifecycleReviewUseCase useCase;

    public LifecycleReviewController(LifecycleReviewUseCase useCase) {
        this.useCase = useCase;
    }

    @PostMapping("/{itemId}/submit")
    public ApiResponse<TransitionResult> submit(@PathVariable Long itemId) {
        return ok(useCase.submit(itemId));
    }

    @PostMapping("/{itemId}/approve")
    public ApiResponse<TransitionResult> approve(@PathVariable Long itemId,
                                                 @RequestBody(required = false) CommentRequest request) {
        return ok(useCase.approve(itemId, request == null ? null : request.getComment()));
    }

    @PostMapping("/{itemId}/reject")
    public ApiResponse<TransitionResult> reject(@PathVariable Long itemId,
                                                @RequestBody(required = false) CommentRequest request) {
        return ok(useCase.reject(itemId, request == null ? null : request.getComment()));
    }

    @PostMapping("/{itemId}/deprecate")
    public ApiResponse<TransitionResult> deprecate(@PathVariable Long itemId) {
        return ok(useCase.deprecate(itemId));
    }

    @PostMapping("/{itemId}/archive")
    public ApiResponse<TransitionResult> archive(@PathVariable Long itemId) {
        return ok(useCase.archive(itemId));
    }

    @PostMapping("/{itemId}/restore")
    public ApiResponse<TransitionResult> restore(@PathVariable Long itemId) {
        return ok(useCase.restore(itemId));
    }

    @PostMapping("/{itemId}/steward")
    public ApiResponse<Void> assignSteward(@PathVariable Long itemId,
                                           @RequestBody StewardRequest request) {
        useCase.assignSteward(itemId, request.getSteward());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/{itemId}/history")
    public ApiResponse<List<ReviewAuditEntity>> history(@PathVariable Long itemId) {
        return ApiResponse.success(useCase.history(itemId), TraceIdHolder.getOrCreate());
    }

    private ApiResponse<TransitionResult> ok(TransitionResult result) {
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    public static class CommentRequest {
        private String comment;
        public String getComment() { return comment; }
        public void setComment(String comment) { this.comment = comment; }
    }

    public static class StewardRequest {
        @NotNull(message = "steward is required")
        private String steward;
        public String getSteward() { return steward; }
        public void setSteward(String steward) { this.steward = steward; }
    }
}
