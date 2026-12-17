package com.airag.application.review;

import com.airag.application.notification.ReviewNotificationHelper;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.review.ReviewStatus;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * FAQ 审批用例：与文档审批共用 {@link ReviewStatus} 词表与 {@code kb_review_audit} 留痕表，
 * 通过 resource_type=faq 区分实体。权限与文档一致：平台超管恒可，团队 ADMIN+ 可审本团队。
 */
@Component
public class FaqReviewUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqReviewUseCase.class);

    private final FaqRepository faqRepository;
    private final ReviewAuditRepository auditRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final TeamAuthorizationService authorizationService;
    private final CurrentIdentityProvider identityProvider;

    /** 审批通知助手：可选注入，缺席时跳过通知（兼容旧单测与无通知环境）。 */
    private ReviewNotificationHelper notificationHelper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNotificationHelper(ReviewNotificationHelper notificationHelper) {
        this.notificationHelper = notificationHelper;
    }

    public FaqReviewUseCase(FaqRepository faqRepository,
                            ReviewAuditRepository auditRepository,
                            KnowledgeBaseRepository knowledgeBaseRepository,
                            TeamAuthorizationService authorizationService,
                            CurrentIdentityProvider identityProvider) {
        this.faqRepository = faqRepository;
        this.auditRepository = auditRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.authorizationService = authorizationService;
        this.identityProvider = identityProvider;
    }

    /**
     * 待审 FAQ 分页列表。平台超管可看全部；团队 ADMIN+ 只看本团队；普通成员拒绝。
     */
    public PageVO<FaqDetailVO> listPending(Long teamId, Long kbId, String keyword,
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
            scopeTeamId = kbId != null ? scopeTeamId : teamId;
        } else {
            Long userId = identityProvider.getCurrentUserId();
            if (scopeTeamId == null) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "请指定团队或知识库");
            }
            authorizationService.requireAdminPlus(scopeTeamId, userId);
        }
        IPage<FaqEntity> page = faqRepository.selectPendingReviewPage(
                scopeTeamId, kbId, keyword, pageNo, pageSize);
        List<FaqDetailVO> list = page.getRecords().stream().map(this::toVO).toList();
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    /** 审批通过：in_review → published，通过后立即进入检索。 */
    public void approve(Long faqId, String comment) {
        transition(faqId, ReviewStatus.IN_REVIEW, ReviewStatus.PUBLISHED, "approve", comment);
    }

    /** 审批驳回：in_review → draft，需填写意见。 */
    public void reject(Long faqId, String comment) {
        if (comment == null || comment.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "驳回必须填写意见");
        }
        transition(faqId, ReviewStatus.IN_REVIEW, ReviewStatus.DRAFT, "reject", comment);
    }

    private void transition(Long faqId, ReviewStatus from, ReviewStatus to,
                            String action, String comment) {
        FaqEntity faq = requireFaq(faqId);
        requireReviewerOrAdmin(faq);
        ReviewStatus current = ReviewStatus.fromCode(faq.getReviewStatus());
        if (current != from) {
            throw new BizException(ErrorCodes.CONFLICT, "当前状态(" + current.getLabel() + ")不允许该审批操作");
        }
        int rows = faqRepository.updateReviewStatus(faqId, from.getCode(), to.getCode());
        if (rows == 0) {
            throw new BizException(ErrorCodes.CONFLICT, "状态已变更，请刷新后重试");
        }
        writeAudit(faqId, from, to, action, comment);
        LOGGER.info("【FAQ审批】状态跃迁成功 | faqId={} | {} -> {} | action={}",
                faqId, from.getCode(), to.getCode(), action);
        if (notificationHelper != null) {
            notificationHelper.notifyFaqDecision(faq, to == ReviewStatus.PUBLISHED, comment);
        }
    }

    /** FAQ 审批历史。 */
    public List<ReviewAuditEntity> history(Long faqId) {
        requireFaq(faqId);
        return auditRepository.findByFaqId(faqId);
    }

    private FaqEntity requireFaq(Long faqId) {
        FaqEntity faq = faqRepository.findById(faqId);
        if (faq == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "FAQ 不存在");
        }
        return faq;
    }

    private void requireReviewerOrAdmin(FaqEntity faq) {
        if (authorizationService.isPlatformAdmin()) return;
        Long userId = identityProvider.getCurrentUserId();
        Long teamId = resolveTeamId(faq);
        if (teamId != null && authorizationService.isAdminPlus(teamId, userId)) return;
        throw new BizException(ErrorCodes.FORBIDDEN, "仅团队管理员或平台管理员可审批 FAQ");
    }

    private Long resolveTeamId(FaqEntity faq) {
        if (faq.getTeamId() != null) return faq.getTeamId();
        if (faq.getKbId() == null) return null;
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(faq.getKbId());
        return kb == null ? null : kb.getTeamId();
    }

    private void writeAudit(Long faqId, ReviewStatus from, ReviewStatus to,
                            String action, String comment) {
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setResourceType(ReviewAuditEntity.RESOURCE_FAQ);
            audit.setItemId(faqId);
            audit.setFromStatus(from.getCode());
            audit.setToStatus(to.getCode());
            Long userId = identityProvider.getCurrentUserId();
            audit.setActor(userId == null ? "unknown" : String.valueOf(userId));
            audit.setAction(action);
            audit.setComment(comment);
            auditRepository.save(audit);
        } catch (RuntimeException e) {
            LOGGER.warn("【FAQ审批】审计留痕写入失败 | faqId={} | reason={}", faqId, e.getMessage());
        }
    }

    private FaqDetailVO toVO(FaqEntity e) {
        FaqDetailVO vo = new FaqDetailVO();
        vo.setId(e.getId());
        vo.setKbId(e.getKbId());
        vo.setQuestion(e.getQuestion());
        vo.setQuestionAlias(e.getQuestionAlias());
        vo.setAnswer(e.getAnswer());
        vo.setFaqCategory(e.getFaqCategory());
        vo.setProductLine(e.getProductLine());
        vo.setSourceType(e.getSourceType());
        vo.setReviewStatus(e.getReviewStatus());
        return vo;
    }
}
