package com.airag.controller;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.domain.search.service.SourceAuthorityArbiter;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.KnowledgeMaintenanceTicketEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.KnowledgeMaintenanceTicketRepository;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识维护工单入口：查询、关闭与转入审批。
 *
 * <p>工单是「维护提醒」而非审批：关闭只代表已处理，不改变文档状态；
 * 需要止损时通过 {@code /deprecate} 转入既有生命周期审批（弃用退出检索，可恢复），
 * 后续修订/删除仍走审批工作台，不在这里另起审批语义。</p>
 */
@RestController
@RequestMapping("/rag/maintenance-tickets")
public class KnowledgeMaintenanceTicketController {

    private final KnowledgeMaintenanceTicketRepository ticketRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final LifecycleReviewUseCase lifecycleReviewUseCase;

    public KnowledgeMaintenanceTicketController(
            KnowledgeMaintenanceTicketRepository ticketRepository,
            KnowledgeItemRepository knowledgeItemRepository,
            LifecycleReviewUseCase lifecycleReviewUseCase) {
        this.ticketRepository = ticketRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.lifecycleReviewUseCase = lifecycleReviewUseCase;
    }

    /** 工单列表：管理员看全量，普通用户看自己反馈的或自己负责文档的工单。 */
    @GetMapping
    public ApiResponse<PageVO<KnowledgeMaintenanceTicketEntity>> list(
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String issueType,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Long kbId) {
        boolean admin = PermissionHelper.isTeamAdmin();
        Long viewerId = PermissionHelper.getCurrentUserId();
        List<KnowledgeMaintenanceTicketEntity> items = ticketRepository.findPage(
                pageNo, pageSize, status, issueType, source, kbId, viewerId, admin);
        long total = ticketRepository.countPage(status, issueType, source, kbId, viewerId, admin);
        return ApiResponse.success(PageVO.of(pageNo, pageSize, total, items),
                TraceIdHolder.getOrCreate());
    }

    /** 关闭工单：负责人、反馈提交人或管理员。 */
    @PostMapping("/{id}/close")
    public ApiResponse<Void> close(@PathVariable("id") Long id) {
        KnowledgeMaintenanceTicketEntity ticket = requireTicket(id);
        requireCanHandle(ticket);
        ticketRepository.close(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 转入审批：将文档标记为弃用（退出检索、可恢复），由既有生命周期审批流承接后续处置。
     * 不直接删除文档，也不改变既有审批状态机。
     */
    @PostMapping("/{id}/deprecate")
    public ApiResponse<Void> deprecate(@PathVariable("id") Long id) {
        KnowledgeMaintenanceTicketEntity ticket = requireTicket(id);
        requireCanHandle(ticket);
        TransitionResult result = lifecycleReviewUseCase.deprecate(ticket.getItemId());
        if (!result.ok()) {
            throw new BizException(ErrorCodes.CONFLICT,
                    result.message() == null ? "转入审批失败" : result.message());
        }
        ticketRepository.close(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private KnowledgeMaintenanceTicketEntity requireTicket(Long id) {
        KnowledgeMaintenanceTicketEntity ticket = ticketRepository.findById(id);
        if (ticket == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "工单不存在");
        }
        return ticket;
    }

    private void requireCanHandle(KnowledgeMaintenanceTicketEntity ticket) {
        if (PermissionHelper.isTeamAdmin()) {
            return;
        }
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId != null && userId.equals(ticket.getReportedBy())) {
            return;
        }
        KnowledgeItemEntity item = knowledgeItemRepository.findById(ticket.getItemId());
        String ownerAttr = item == null ? null : SourceAuthorityArbiter.readOwner(item.getExtAttrs());
        if (item != null && userId != null
                && (userId.equals(item.getOwnerId())
                    || (ownerAttr != null && ownerAttr.equals(String.valueOf(userId))))) {
            return;
        }
        throw new BizException(ErrorCodes.FORBIDDEN, "仅文档负责人、反馈提交人或管理员可处理该工单");
    }
}
