package com.airag.application.faq;

import com.airag.application.notification.ReviewNotificationHelper;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.service.FaqDomainService;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.domain.review.ReviewStatus;
import com.airag.domain.review.TeamReviewPolicyService;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class FaqUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqUseCase.class);

    private final FaqDomainService faqDomainService;
    private final FaqNegativeGenerator faqNegativeGenerator;
    private final TeamReviewPolicyService reviewPolicyService;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ReviewAuditRepository reviewAuditRepository;
    private final CurrentIdentityProvider identityProvider;

    /** 审批通知助手与 FAQ 仓储：可选注入，缺席时跳过提交通知（兼容旧单测）。 */
    private ReviewNotificationHelper notificationHelper;
    private FaqRepository faqRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNotificationHelper(ReviewNotificationHelper notificationHelper) {
        this.notificationHelper = notificationHelper;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setFaqRepository(FaqRepository faqRepository) {
        this.faqRepository = faqRepository;
    }

    public FaqUseCase(FaqDomainService faqDomainService, FaqNegativeGenerator faqNegativeGenerator,
                      TeamReviewPolicyService reviewPolicyService,
                      KnowledgeBaseRepository knowledgeBaseRepository,
                      ReviewAuditRepository reviewAuditRepository,
                      CurrentIdentityProvider identityProvider) {
        this.faqDomainService = faqDomainService;
        this.faqNegativeGenerator = faqNegativeGenerator;
        this.reviewPolicyService = reviewPolicyService;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.reviewAuditRepository = reviewAuditRepository;
        this.identityProvider = identityProvider;
    }

    public FaqDetailVO create(CreateFaqCommand command) {
        LOGGER.info("【FAQ】创建FAQ | kbId={} | question={}", command.getKbId(),
                command.getQuestion() != null ? command.getQuestion().substring(0, Math.min(command.getQuestion().length(), 50)) : "null");
        // 审批判态：不信任前端传的 reviewStatus，按登录身份 + 团队策略决定初始值
        Long teamId = resolveTeamId(command.getKbId());
        TeamReviewPolicyService.InitialStatus initial = reviewPolicyService.resolveInitialStatus(teamId);
        command.setReviewStatus(initial.reviewStatus());
        // 归属：团队 ID 取自知识库（权威来源）、创建人取登录身份，均落 kb_faq.team_id/created_by
        command.setTeamId(teamId);
        Long currentUserId = identityProvider.getCurrentUserId();
        if (currentUserId != null) {
            command.setCreatedBy(currentUserId);
        }
        LOGGER.info("【FAQ审批判态】teamId={} | reviewStatus={} | bypassed={}",
                teamId, initial.reviewStatus(), initial.bypassed());
        FaqDetailVO created = faqDomainService.create(command);
        if (initial.bypassed()) {
            writeBypassAudit(created.getId(), initial.role());
        } else if (notificationHelper != null && faqRepository != null) {
            // 非豁免（普通成员提交，进入 in_review）→ 通知团队 ADMIN+ 待审
            FaqEntity faq = faqRepository.findById(created.getId());
            if (faq != null) {
                notificationHelper.notifyFaqSubmitted(faq, command.getKbId(), identityProvider.getCurrentUserId());
            }
        }
        return created;
    }

    /** 平台超管/团队管理员创建 FAQ 豁免审批时留痕，失败不阻断创建。 */
    private void writeBypassAudit(Long faqId, com.airag.domain.enums.MemberRole role) {
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setResourceType(ReviewAuditEntity.RESOURCE_FAQ);
            audit.setItemId(faqId);
            audit.setFromStatus(ReviewStatus.DRAFT.getCode());
            audit.setToStatus(ReviewStatus.PUBLISHED.getCode());
            Long userId = identityProvider.getCurrentUserId();
            audit.setActor(userId == null ? "unknown" : String.valueOf(userId));
            audit.setAction("admin_bypass");
            audit.setComment("团队审批开启，管理员创建FAQ直接发布（角色="
                    + (role == null ? "platform-admin" : role.getCode()) + "）");
            reviewAuditRepository.save(audit);
        } catch (Exception e) {
            LOGGER.warn("【FAQ审批判态】豁免审计写入失败，不阻断创建 | faqId={} | reason={}",
                    faqId, e.getMessage());
        }
    }

    private Long resolveTeamId(Long kbId) {
        if (kbId == null) return null;
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        return kb == null ? null : kb.getTeamId();
    }

    public FaqDetailVO update(UpdateFaqCommand command) {
        LOGGER.info("【FAQ】更新FAQ | faqId={}", command.getFaqId());
        // 审批态不允许通过常规编辑接口改写，防止绕过审批流；审批只走 approve/reject
        command.setReviewStatus(null);
        return faqDomainService.update(command);
    }

    public void delete(Long faqId) {
        LOGGER.info("【FAQ】删除FAQ | faqId={}", faqId);
        faqDomainService.delete(faqId);
    }

    public FaqDetailVO get(Long faqId) {
        return faqDomainService.get(faqId);
    }

    public List<FaqDetailVO> list(Long kbId, String productLine, String faqCategory) {
        return faqDomainService.list(kbId, productLine, faqCategory);
    }

    public List<ItemChunkVO> listChunks(Long itemId) {
        return faqDomainService.listChunks(itemId);
    }

    /** AI 生成反例问候选（仅返回候选，不写库）。 */
    public FaqNegativeGenerator.FaqNegativeSuggestion suggestNegatives(Long kbId, String question,
                                                                        String questionAlias, String answer) {
        LOGGER.info("【FAQ】请求AI生成反例问 | kbId={} | question={}", kbId,
                question != null ? question.substring(0, Math.min(question.length(), 50)) : "null");
        return faqNegativeGenerator.suggest(kbId, question, questionAlias, answer);
    }

    /** AI 生成相似问候选（仅返回候选，不写库）。 */
    public FaqNegativeGenerator.FaqAliasSuggestion suggestAliases(Long kbId, String question, String answer) {
        LOGGER.info("【FAQ】请求AI生成相似问 | kbId={} | question={}", kbId,
                question != null ? question.substring(0, Math.min(question.length(), 50)) : "null");
        return faqNegativeGenerator.suggestAliases(kbId, question, answer);
    }
}
