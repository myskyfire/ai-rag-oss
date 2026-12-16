package com.airag.application.review;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.review.LifecycleReviewService;
import com.airag.domain.review.LifecycleReviewService.Action;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 知识生命周期审批用例（P1-7）。
 *
 * <p>权限：submit 由 owner/steward/admin；approve/reject 由 admin 或指定 reviewer；
 * deprecate/archive/restore 由 owner/steward/admin。身份取登录上下文，不信任 body。</p>
 */
@Component
public class LifecycleReviewUseCase {

    private final LifecycleReviewService reviewService;
    private final KnowledgeItemRepository itemRepository;
    private final ReviewAuditRepository auditRepository;

    public LifecycleReviewUseCase(LifecycleReviewService reviewService,
                                  KnowledgeItemRepository itemRepository,
                                  ReviewAuditRepository auditRepository) {
        this.reviewService = reviewService;
        this.itemRepository = itemRepository;
        this.auditRepository = auditRepository;
    }

    public TransitionResult submit(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        return reviewService.transition(item, Action.SUBMIT, actor(), null);
    }

    public TransitionResult approve(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        return reviewService.transition(item, Action.APPROVE, actor(), comment);
    }

    public TransitionResult reject(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        return reviewService.transition(item, Action.REJECT, actor(), comment);
    }

    public TransitionResult deprecate(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        return reviewService.transition(item, Action.DEPRECATE, actor(), null);
    }

    public TransitionResult archive(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        return reviewService.transition(item, Action.ARCHIVE, actor(), null);
    }

    public TransitionResult restore(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        return reviewService.transition(item, Action.RESTORE, actor(), null);
    }

    /** 分配 steward（仅 admin）。 */
    public void assignSteward(Long itemId, String steward) {
        requireItem(itemId);
        if (!PermissionHelper.isAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可分配内容责任人");
        }
        itemRepository.assignSteward(itemId, steward);
    }

    public List<ReviewAuditEntity> history(Long itemId) {
        requireItem(itemId);
        return auditRepository.findByItemId(itemId);
    }

    private KnowledgeItemEntity requireItem(Long itemId) {
        KnowledgeItemEntity item = itemRepository.findById(itemId);
        if (item == null || (item.getIsDeleted() != null && item.getIsDeleted() == 1)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识条目不存在");
        }
        return item;
    }

    private String actor() {
        Long userId = PermissionHelper.getCurrentUserId();
        return userId == null ? "unknown" : String.valueOf(userId);
    }

    private void requireOwnerOrStewardOrAdmin(KnowledgeItemEntity item) {
        if (PermissionHelper.isAdmin()) return;
        Long userId = PermissionHelper.getCurrentUserId();
        boolean owner = userId != null && userId.equals(item.getOwnerId());
        boolean steward = userId != null && String.valueOf(userId).equals(item.getSteward());
        if (!owner && !steward) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅内容责任人、steward 或管理员可执行该操作");
        }
    }

    private void requireReviewerOrAdmin(KnowledgeItemEntity item) {
        if (PermissionHelper.isAdmin()) return;
        Long userId = PermissionHelper.getCurrentUserId();
        boolean reviewer = userId != null && String.valueOf(userId).equals(item.getReviewer());
        if (!reviewer) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅指定审批人或管理员可审批");
        }
    }
}
