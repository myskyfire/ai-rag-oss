package com.airag.application.review;

import com.airag.application.notification.ReviewNotificationHelper;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.item.service.KnowledgeItemConverter;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.review.LifecycleReviewService;
import com.airag.domain.review.LifecycleReviewService.Action;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.domain.review.ReviewStatus;
import com.airag.domain.review.TeamReviewPolicyService;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import com.baomidou.mybatisplus.core.metadata.IPage;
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

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(LifecycleReviewUseCase.class);

    private final LifecycleReviewService reviewService;
    private final KnowledgeItemRepository itemRepository;
    private final ReviewAuditRepository auditRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final TeamAuthorizationService authorizationService;
    private final CurrentIdentityProvider identityProvider;
    private final KnowledgeItemDomainService knowledgeItemDomainService;

    /** 预审扫描报告：可选注入，缺席时查询返回 null。 */
    private com.airag.infrastructure.repository.ItemScanReportRepository scanReportRepository;

    /** 审批通知助手：可选注入，缺席时跳过通知（兼容旧单测与无通知环境）。 */
    private ReviewNotificationHelper notificationHelper;

    /** 团队审批策略：可选注入，缺席时按"需审批"保守处理。 */
    private TeamReviewPolicyService reviewPolicyService;

    /** 对象存储：方案乙 cancel 时回收已落库但未入库的孤儿对象；可选注入兼容旧单测。 */
    private com.airag.domain.item.port.ObjectStorage objectStorage;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setScanReportRepository(com.airag.infrastructure.repository.ItemScanReportRepository scanReportRepository) {
        this.scanReportRepository = scanReportRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNotificationHelper(ReviewNotificationHelper notificationHelper) {
        this.notificationHelper = notificationHelper;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setReviewPolicyService(TeamReviewPolicyService reviewPolicyService) {
        this.reviewPolicyService = reviewPolicyService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setObjectStorage(com.airag.domain.item.port.ObjectStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    public LifecycleReviewUseCase(LifecycleReviewService reviewService,
                                  KnowledgeItemRepository itemRepository,
                                  ReviewAuditRepository auditRepository,
                                  KnowledgeBaseRepository knowledgeBaseRepository,
                                  TeamAuthorizationService authorizationService,
                                  CurrentIdentityProvider identityProvider,
                                  KnowledgeItemDomainService knowledgeItemDomainService) {
        this.reviewService = reviewService;
        this.itemRepository = itemRepository;
        this.auditRepository = auditRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.authorizationService = authorizationService;
        this.identityProvider = identityProvider;
        this.knowledgeItemDomainService = knowledgeItemDomainService;
    }

    /**
     * 待审条目分页列表（审批工作台）。
     *
     * <p>权限：平台超管可看全部；团队 ADMIN+ 只看本团队；普通成员看不到待审列表。
     * 指定 kbId 时按其归属团队校验，防止跨团队越权查看。身份取登录上下文。</p>
     */
    public PageVO<KnowledgeItemDetailVO> listPending(Long teamId, Long kbId, String keyword,
                                                      int pageNo, int pageSize) {
        boolean platformAdmin = authorizationService.isPlatformAdmin();
        Long scopeTeamId;
        if (kbId != null) {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
            if (kb == null) {
                throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识库不存在");
            }
            scopeTeamId = kb.getTeamId();
        } else {
            scopeTeamId = teamId;
        }
        if (platformAdmin) {
            // 超管不过滤团队；若显式指定了 teamId/kbId 则按其过滤
            scopeTeamId = kbId != null ? scopeTeamId : teamId;
        } else {
            Long userId = identityProvider.getCurrentUserId();
            if (scopeTeamId == null) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "请指定团队或知识库");
            }
            authorizationService.requireAdminPlus(scopeTeamId, userId);
        }
        IPage<KnowledgeItemEntity> page = itemRepository.selectPendingReviewPage(
                scopeTeamId, kbId, keyword, pageNo, pageSize);
        List<KnowledgeItemDetailVO> list = page.getRecords().stream()
                .map(e -> KnowledgeItemConverter.toDetail(e, null))
                .toList();
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    public TransitionResult submit(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        TransitionResult result = reviewService.transition(item, Action.SUBMIT, actor(), null);
        if (result.ok() && notificationHelper != null) {
            notificationHelper.notifyItemSubmitted(item, identityProvider.getCurrentUserId());
        }
        return result;
    }

    public TransitionResult approve(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        TransitionResult result = reviewService.transition(item, Action.APPROVE, actor(), comment);
        // V2：审批通过后（in_review -> approved_pending_index）立即下发入库任务。
        // 状态已 CAS 成功，入库下发不得回滚审批结果；下发内部有 outbox + 调度补偿兜底。
        if (result.ok()) {
            try {
                String taskCode = knowledgeItemDomainService.enqueueIngestForItem(itemId);
                LOGGER.info("【审批入库】审批通过已触发入库 | itemId={} | taskCode={}", itemId, taskCode);
            } catch (Exception e) {
                LOGGER.warn("【审批入库】入库下发失败，等待补偿任务重试 | itemId={} | reason={}",
                    itemId, e.getMessage());
            }
            if (notificationHelper != null) {
                notificationHelper.notifyItemDecisionTo(item, true, comment);
            }
        }
        return result;
    }

    public TransitionResult reject(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        TransitionResult result = reviewService.transition(item, Action.REJECT, actor(), comment);
        if (result.ok() && notificationHelper != null) {
            notificationHelper.notifyItemDecisionTo(item, false, comment);
        }
        return result;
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

    /**
     * 申请删除：仅已发布（retrievable）条目在团队开启审批且全局审批总闸开启时，
     * 进入 pending_delete 待审（条目保留、退出检索），由 ADMIN+ 在审批工作台裁决。
     *
     * <p>未发布态（draft/in_review/approved_pending_index/deprecated/archived）本身不可检索、
     * 未进入对外知识池，无需删除审批保护，直接物理删除（软删 + CLEANUP）并留痕，
     * 避免状态机拒绝 REQUEST_DELETE 后调用方静默返回成功却未删除。</p>
     */
    public TransitionResult requestDelete(Long itemId) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireOwnerOrStewardOrAdmin(item);
        boolean needApproval = reviewService.isEnabled()
                && (reviewPolicyService == null
                    || reviewPolicyService.isReviewRequired(resolveTeamId(item)));
        ReviewStatus current = ReviewStatus.fromCode(item.getReviewStatus());
        if (!needApproval || (!current.retrievable() && current != ReviewStatus.PENDING_DELETE)) {
            knowledgeItemDomainService.deleteItem(itemId);
            if (needApproval) {
                writeDeleteAudit(item, current, "direct_delete", "未发布态直接删除，无需审批");
            }
            LOGGER.info("【删除审批】直接删除 | itemId={} | status={} | needApproval={}",
                    itemId, current.getCode(), needApproval);
            return new TransitionResult(true, current.getCode(), "deleted", "已删除");
        }
        if (current == ReviewStatus.PENDING_DELETE) {
            return TransitionResult.fail("该条目已在待删除审批中，请到审批工作台裁决");
        }
        TransitionResult result = reviewService.transition(item, Action.REQUEST_DELETE, actor(), null);
        if (result.ok() && notificationHelper != null) {
            notificationHelper.notifyDeleteRequested(item, identityProvider.getCurrentUserId());
        }
        return result;
    }

    /** 批准删除：ADMIN+ 裁决通过后真正执行删除（软删 + CLEANUP），并写审批留痕、通知提交人。 */
    public TransitionResult approveDelete(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        ReviewStatus current = ReviewStatus.fromCode(item.getReviewStatus());
        if (current != ReviewStatus.PENDING_DELETE) {
            return TransitionResult.fail("当前状态(" + current.getLabel() + ")不是待删除审批");
        }
        knowledgeItemDomainService.deleteItem(itemId);
        writeDeleteAudit(item, ReviewStatus.PENDING_DELETE, "approve_delete", comment);
        LOGGER.info("【删除审批】批准删除 | itemId={}", itemId);
        if (notificationHelper != null) {
            notificationHelper.notifyItemDecisionTo(item, true, comment);
        }
        return new TransitionResult(true, current.getCode(), "deleted", null);
    }

    /** 驳回删除申请：pending_delete → published，恢复可见，并通知提交人。 */
    public TransitionResult cancelDelete(Long itemId, String comment) {
        KnowledgeItemEntity item = requireItem(itemId);
        requireReviewerOrAdmin(item);
        TransitionResult result = reviewService.transition(item, Action.CANCEL_DELETE, actor(), comment);
        if (result.ok() && notificationHelper != null) {
            notificationHelper.notifyItemDecisionTo(item, false, comment);
        }
        return result;
    }

    /** 待删除审批分页列表（权限同待审列表）。 */
    public PageVO<KnowledgeItemDetailVO> listPendingDelete(Long teamId, Long kbId, String keyword,
                                                            int pageNo, int pageSize) {
        Long scopeTeamId = resolveListScopeTeamId(teamId, kbId);
        IPage<KnowledgeItemEntity> page = itemRepository.selectByReviewStatus(
                ReviewStatus.PENDING_DELETE.getCode(), scopeTeamId, kbId, keyword, pageNo, pageSize);
        List<KnowledgeItemDetailVO> list = page.getRecords().stream()
                .map(e -> KnowledgeItemConverter.toDetail(e, null))
                .toList();
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    /** 抽取待审/待删列表的团队范围与权限校验。 */
    private Long resolveListScopeTeamId(Long teamId, Long kbId) {
        boolean platformAdmin = authorizationService.isPlatformAdmin();
        Long scopeTeamId;
        if (kbId != null) {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
            if (kb == null) {
                throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识库不存在");
            }
            scopeTeamId = kb.getTeamId();
        } else {
            scopeTeamId = teamId;
        }
        if (platformAdmin) {
            return kbId != null ? scopeTeamId : teamId;
        }
        Long userId = identityProvider.getCurrentUserId();
        if (scopeTeamId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "请指定团队或知识库");
        }
        authorizationService.requireAdminPlus(scopeTeamId, userId);
        return scopeTeamId;
    }

    /** 删除审批（批准）留痕，失败不回滚删除。 */
    private void writeDeleteAudit(KnowledgeItemEntity item, ReviewStatus from, String action, String comment) {
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setItemId(item.getId());
            audit.setFromStatus(from.getCode());
            audit.setToStatus("deleted");
            audit.setActor(actor());
            audit.setAction(action);
            audit.setComment(comment);
            auditRepository.save(audit);
        } catch (RuntimeException e) {
            LOGGER.warn("【删除审批】审计留痕写入失败 | itemId={} | reason={}", item.getId(), e.getMessage());
        }
    }

    /** 分配 steward（仅 admin）。 */
    public void assignSteward(Long itemId, String steward) {
        requireItem(itemId);
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可分配内容责任人");
        }
        itemRepository.assignSteward(itemId, steward);
    }

    public List<ReviewAuditEntity> history(Long itemId) {
        requireItem(itemId);
        return auditRepository.findByItemId(itemId);
    }

    // ===== V2 预审扫描报告与上传者确认 =====

    /** 查询条目的预审扫描报告；无报告返回 null。 */
    public com.airag.infrastructure.entity.ItemScanReportEntity scanReport(Long itemId) {
        requireItem(itemId);
        return scanReportRepository == null ? null : scanReportRepository.findByItemId(itemId);
    }

    /**
     * 上传者对扫描问题做确认（方案乙：上传后确认卡）。
     *
     * <p>权限：仅上传者本人或团队/平台管理员可确认，防止越权操作他人条目。</p>
     * <p>continue：写责任自负审计；若条目因扫描问题停在 in_review 且当前用户是管理员，
     * 则兑现豁免、责任自负直接触发入库（in_review→approved_pending_index→下发任务）；
     * 普通成员保持 in_review 等待正常审批流。
     * cancel：条目退回 draft，并回收已落 MinIO 但未入库的孤儿对象，全程审计留痕。</p>
     */
    public void confirmScan(Long itemId, String action) {
        KnowledgeItemEntity item = requireItem(itemId);
        if (!"continue".equals(action) && !"cancel".equals(action)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "确认动作必须是 continue 或 cancel");
        }
        requireUploaderOrAdmin(item);

        Long uid = identityProvider.getCurrentUserId();
        String fromStatus = item.getReviewStatus();
        if (scanReportRepository != null) {
            try {
                scanReportRepository.recordConfirmation(itemId, uid, action);
            } catch (RuntimeException e) {
                // 报告表写入失败（如 schema 未迁移/DB 抖动）不阻断确认主流程；
                // 审计表仍会记录确认动作，可溯源不受影响。
                LOGGER.warn("【预审确认】确认记录落库失败，不阻断确认 | itemId={} | reason={}",
                    itemId, e.getMessage());
            }
        }

        if ("continue".equals(action)) {
            // 可溯源：上传者知悉扫描问题后坚持上传，写审计
            writeConfirmAudit(itemId, fromStatus, uid, "scan_confirm_continue",
                "上传者知悉预审扫描问题后选择继续上传（责任自负）");
            // 管理员在确认卡点"继续"时兑现豁免：进入待入库态并立即下发入库任务（责任自负）。
            // 普通成员不在此入库，仍走 in_review 的常规审批流。
            if (com.airag.domain.review.ReviewStatus.IN_REVIEW.getCode().equals(fromStatus)
                    && isAdminFor(item)) {
                int rows = itemRepository.updateReviewStatus(
                    itemId, com.airag.domain.review.ReviewStatus.IN_REVIEW.getCode(),
                    com.airag.domain.review.ReviewStatus.APPROVED_PENDING_INDEX.getCode(),
                    null, null, null);
                if (rows > 0) {
                    try {
                        knowledgeItemDomainService.enqueueIngestForItem(itemId);
                        LOGGER.info("【预审确认】管理员责任自负，已下发入库 | itemId={}", itemId);
                    } catch (RuntimeException e) {
                        LOGGER.warn("【预审确认】入库下发失败，等待补偿 | itemId={} | reason={}",
                            itemId, e.getMessage());
                    }
                    writeConfirmAudit(itemId,
                        com.airag.domain.review.ReviewStatus.IN_REVIEW.getCode(), uid,
                        "admin_bypass_after_confirm",
                        "管理员知悉预审扫描问题后确认继续，责任自负直接入库");
                }
            }
            return;
        }

        // cancel：draft/in_review → draft（CAS 幂等），回收孤儿对象
        if (com.airag.domain.review.ReviewStatus.IN_REVIEW.getCode().equals(fromStatus)) {
            itemRepository.updateReviewStatus(
                itemId, com.airag.domain.review.ReviewStatus.IN_REVIEW.getCode(),
                com.airag.domain.review.ReviewStatus.DRAFT.getCode(), null, null, null);
        }
        writeConfirmAudit(itemId, fromStatus, uid, "scan_confirm_cancel",
            "上传者取消上传，条目退回草稿并回收对象存储文件");
        reclaimObject(item);
    }

    /** 仅上传者本人、steward 或管理员可确认。 */
    private void requireUploaderOrAdmin(KnowledgeItemEntity item) {
        if (isAdminFor(item)) return;
        Long uid = identityProvider.getCurrentUserId();
        boolean uploader = uid != null && (uid.equals(item.getCreatedBy()) || uid.equals(item.getOwnerId()));
        boolean steward = uid != null && String.valueOf(uid).equals(item.getSteward());
        if (!uploader && !steward) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅上传者本人或管理员可确认扫描结果");
        }
    }

    /** 是否平台超管或团队 ADMIN+。 */
    private boolean isAdminFor(KnowledgeItemEntity item) {
        if (authorizationService.isPlatformAdmin() || PermissionHelper.isAdmin()) return true;
        Long uid = identityProvider.getCurrentUserId();
        Long teamId = resolveTeamId(item);
        return teamId != null && authorizationService.isAdminPlus(teamId, uid);
    }

    /** cancel 后回收对象：仅本次上传落库、尚未入库的孤儿对象。失败只记日志，由悬挂态补偿兜底。 */
    private void reclaimObject(KnowledgeItemEntity item) {
        if (objectStorage == null) return;
        try {
            com.airag.infrastructure.entity.FileAssetEntity asset =
                itemRepository.findFileAsset(item.getFileId());
            String objectKey = asset == null ? null : asset.getObjectKey();
            if (objectKey != null && !objectKey.isBlank()) {
                objectStorage.deleteObject(objectKey);
                LOGGER.info("【预审确认】孤儿对象已回收 | itemId={} | objectKey={}", item.getId(), objectKey);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("【预审确认】对象回收失败，待悬挂态补偿 | itemId={} | reason={}",
                item.getId(), e.getMessage());
        }
    }

    private void writeConfirmAudit(Long itemId, String fromStatus, Long uid, String action, String comment) {
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setItemId(itemId);
            audit.setFromStatus(fromStatus);
            audit.setToStatus(fromStatus);
            audit.setActor(uid == null ? "unknown" : String.valueOf(uid));
            audit.setAction(action);
            audit.setComment(comment);
            auditRepository.save(audit);
        } catch (RuntimeException e) {
            LOGGER.warn("【预审确认】审计留痕失败 | itemId={} | action={} | reason={}",
                itemId, action, e.getMessage());
        }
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
        // 平台超管恒可审批（与团队 RBAC 正交）
        if (authorizationService.isPlatformAdmin()) return;
        Long userId = identityProvider.getCurrentUserId();
        // 指定审批人（保留兼容）
        boolean reviewer = userId != null && String.valueOf(userId).equals(item.getReviewer());
        if (reviewer) return;
        // 团队 ADMIN+ 可审批本团队内容（V1.5 授权矩阵 §7.4）
        Long teamId = resolveTeamId(item);
        if (teamId != null && authorizationService.isAdminPlus(teamId, userId)) return;
        throw new BizException(ErrorCodes.FORBIDDEN, "仅团队管理员、指定审批人或平台管理员可审批");
    }

    /** 取条目所属团队：优先条目冗余 team_id，回落查 KB。 */
    private Long resolveTeamId(KnowledgeItemEntity item) {
        if (item.getTeamId() != null) return item.getTeamId();
        if (item.getKbId() == null) return null;
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(item.getKbId());
        return kb == null ? null : kb.getTeamId();
    }
}
