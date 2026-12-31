package com.airag.controller;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.application.review.PendingReviewCountUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识生命周期审批流接口（P1-7）。
 *
 * <p>单级审批（V2）：draft→in_review→approved_pending_index→[入库成功]→published，
 * 另支持 deprecate/archive/restore、预审扫描报告查询与上传者确认。
 * 需服务端 {@code rag.review.enabled=true} 启用；默认关闭时状态跃迁操作返回明确提示。</p>
 */
@RestController
@RequestMapping("/rag/review")
public class LifecycleReviewController {

    private final LifecycleReviewUseCase useCase;
    private final PendingReviewCountUseCase pendingCountUseCase;

    public LifecycleReviewController(LifecycleReviewUseCase useCase,
                                     PendingReviewCountUseCase pendingCountUseCase) {
        this.useCase = useCase;
        this.pendingCountUseCase = pendingCountUseCase;
    }

    /** 待审条目分页列表：平台超管看全部；团队 ADMIN+ 看本团队（需 teamId 或 kbId）。 */
    @GetMapping("/pending")
    public ApiResponse<PageVO<KnowledgeItemDetailVO>> pending(
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.success(useCase.listPending(teamId, kbId, keyword, pageNo, pageSize),
                TraceIdHolder.getOrCreate());
    }

    /** 待审数汇总（侧栏「内容审批」角标）：权限与待审列表一致，不混入站内未读通知数。 */
    @GetMapping("/pending-count")
    public ApiResponse<com.airag.application.review.PendingReviewCountVO> pendingCount() {
        return ApiResponse.success(pendingCountUseCase.count(), TraceIdHolder.getOrCreate());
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

    /** 待删除审批分页列表：权限同待审列表（超管全部 / 团队 ADMIN+ 本团队）。 */
    @GetMapping("/pending-delete")
    public ApiResponse<PageVO<KnowledgeItemDetailVO>> pendingDelete(
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.success(useCase.listPendingDelete(teamId, kbId, keyword, pageNo, pageSize),
                TraceIdHolder.getOrCreate());
    }

    /** 批准删除：真正删除条目（软删 + CLEANUP），仅 ADMIN+ / 指定审批人 / 平台超管。 */
    @PostMapping("/{itemId}/approve-delete")
    public ApiResponse<TransitionResult> approveDelete(@PathVariable Long itemId,
                                                       @RequestBody(required = false) CommentRequest request) {
        return ok(useCase.approveDelete(itemId, request == null ? null : request.getComment()));
    }

    /** 驳回删除申请：待删除态恢复为已发布，仅 ADMIN+ / 指定审批人 / 平台超管。 */
    @PostMapping("/{itemId}/cancel-delete")
    public ApiResponse<TransitionResult> cancelDelete(@PathVariable Long itemId,
                                                      @RequestBody(required = false) CommentRequest request) {
        return ok(useCase.cancelDelete(itemId, request == null ? null : request.getComment()));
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

    /** V2：查询预审扫描报告（含问题清单与上传者确认记录）。 */
    @GetMapping("/{itemId}/scan-report")
    public ApiResponse<com.airag.infrastructure.entity.ItemScanReportEntity> scanReport(@PathVariable Long itemId) {
        return ApiResponse.success(useCase.scanReport(itemId), TraceIdHolder.getOrCreate());
    }

    /** V2：上传者确认扫描问题（continue 坚持上传 / cancel 取消）。 */
    @PostMapping("/{itemId}/confirm-scan")
    public ApiResponse<Void> confirmScan(@PathVariable Long itemId,
                                         @RequestBody ConfirmScanRequest request) {
        useCase.confirmScan(itemId, request == null ? null : request.getAction());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    public static class ConfirmScanRequest {
        private String action;
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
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
