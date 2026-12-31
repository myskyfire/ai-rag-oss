package com.airag.application.notification;

import com.airag.domain.enums.MemberRole;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.TeamRepository;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 审批通知助手：把"提交/通过/驳回/删除待审"四类事件翻译成通知消息并投递。
 *
 * <p>集中处理三件事：① 解析团队审批人（ADMIN+）作为提交通知的收件人；
 * ② 解析提交人（创建人/责任人）作为结果通知的收件人；③ 统一标题/正文/跳转链接。
 * 全程 fail-soft——解析或投递异常只记日志，绝不抛回审批主流程。</p>
 */
@Component
public class ReviewNotificationHelper {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReviewNotificationHelper.class);

    private final NotificationService notificationService;
    private final TeamRepository teamRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public ReviewNotificationHelper(NotificationService notificationService,
                                    TeamRepository teamRepository,
                                    KnowledgeBaseRepository knowledgeBaseRepository) {
        this.notificationService = notificationService;
        this.teamRepository = teamRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /** 文档提交审批 → 通知团队 ADMIN+（排除提交人本人）。 */
    public void notifyItemSubmitted(KnowledgeItemEntity item, Long submitterId) {
        try {
            Long teamId = resolveItemTeamId(item);
            List<Long> reviewers = resolveReviewers(teamId, submitterId);
            if (reviewers.isEmpty()) {
                return;
            }
            notificationService.send(NotificationMessage.builder()
                    .recipients(reviewers)
                    .type(NotificationEntity.TYPE_REVIEW_SUBMITTED)
                    .title("待审批文档：" + shortTitle(item.getTitle()))
                    .content("文档「" + shortTitle(item.getTitle()) + "」已提交审批，请及时处理。")
                    .resourceType(NotificationEntity.RESOURCE_ITEM)
                    .resourceId(item.getId())
                    .link("/review/pending")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【通知-审批】文档提交通知失败（已降级）| itemId={} | msg={}", item.getId(), e.getMessage());
        }
    }

    /** FAQ 提交审批 → 通知团队 ADMIN+（排除提交人本人）。 */
    public void notifyFaqSubmitted(FaqEntity faq, Long kbId, Long submitterId) {
        try {
            Long teamId = resolveKbTeamId(kbId);
            List<Long> reviewers = resolveReviewers(teamId, submitterId);
            if (reviewers.isEmpty()) {
                return;
            }
            String question = faq.getQuestion() == null ? "" : faq.getQuestion();
            notificationService.send(NotificationMessage.builder()
                    .recipients(reviewers)
                    .type(NotificationEntity.TYPE_REVIEW_SUBMITTED)
                    .title("待审批FAQ：" + abbreviate(question, 40))
                    .content("FAQ「" + abbreviate(question, 80) + "」已提交审批，请及时处理。")
                    .resourceType(NotificationEntity.RESOURCE_FAQ)
                    .resourceId(faq.getId())
                    .link("/review/pending")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【通知-审批】FAQ提交通知失败（已降级）| faqId={} | msg={}", faq.getId(), e.getMessage());
        }
    }

    /** 审批结果（通过/驳回）→ 通知提交人（传实体，避免重复查库）。 */
    public void notifyItemDecisionTo(KnowledgeItemEntity item, boolean approved, String comment) {
        try {
            Long submitter = firstNonNull(item.getCreatedBy(), item.getOwnerId());
            if (submitter == null) {
                return;
            }
            String action = approved ? "已通过" : "已驳回";
            String type = approved ? NotificationEntity.TYPE_REVIEW_APPROVED : NotificationEntity.TYPE_REVIEW_REJECTED;
            String content = "文档「" + shortTitle(item.getTitle()) + "」审批" + action + "。"
                    + (comment != null && !comment.isBlank() ? " 审批意见：" + abbreviate(comment, 200) : "");
            notificationService.send(NotificationMessage.builder()
                    .recipient(submitter)
                    .type(type)
                    .title("文档审批" + action + "：" + shortTitle(item.getTitle()))
                    .content(content)
                    .resourceType(NotificationEntity.RESOURCE_ITEM)
                    .resourceId(item.getId())
                    // 结果通知收件人是提交人，跳消息中心查看审批结论；/review/pending 是审批人待审工作台
                    .link("/notification/list")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【通知-审批】文档结果通知失败（已降级）| itemId={} | msg={}", item.getId(), e.getMessage());
        }
    }

    /** FAQ 审批结果 → 通知提交人。 */
    public void notifyFaqDecision(FaqEntity faq, boolean approved, String comment) {
        try {
            Long submitter = faq.getCreatedBy();
            if (submitter == null) {
                return;
            }
            String action = approved ? "已通过" : "已驳回";
            String type = approved ? NotificationEntity.TYPE_REVIEW_APPROVED : NotificationEntity.TYPE_REVIEW_REJECTED;
            String question = faq.getQuestion() == null ? "" : faq.getQuestion();
            String content = "FAQ「" + abbreviate(question, 80) + "」审批" + action + "。"
                    + (comment != null && !comment.isBlank() ? " 审批意见：" + abbreviate(comment, 200) : "");
            notificationService.send(NotificationMessage.builder()
                    .recipient(submitter)
                    .type(type)
                    .title("FAQ审批" + action + "：" + abbreviate(question, 40))
                    .content(content)
                    .resourceType(NotificationEntity.RESOURCE_FAQ)
                    .resourceId(faq.getId())
                    // 结果通知收件人是提交人，跳消息中心查看审批结论；/review/pending 是审批人待审工作台
                    .link("/notification/list")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【通知-审批】FAQ结果通知失败（已降级）| faqId={} | msg={}", faq.getId(), e.getMessage());
        }
    }

    /** 删除待审 → 通知团队 ADMIN+ 来裁决（排除发起人）。 */
    public void notifyDeleteRequested(KnowledgeItemEntity item, Long actorId) {
        try {
            List<Long> reviewers = resolveReviewers(resolveItemTeamId(item), actorId);
            if (reviewers.isEmpty()) {
                return;
            }
            notificationService.send(NotificationMessage.builder()
                    .recipients(reviewers)
                    .type(NotificationEntity.TYPE_REVIEW_DELETE_REQUESTED)
                    .title("待审批删除：" + shortTitle(item.getTitle()))
                    .content("文档「" + shortTitle(item.getTitle()) + "」已申请删除，请在审批工作台裁决。")
                    .resourceType(NotificationEntity.RESOURCE_ITEM)
                    .resourceId(item.getId())
                    .link("/review/pending")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【通知-审批】删除待审通知失败（已降级）| itemId={} | msg={}", item.getId(), e.getMessage());
        }
    }

    /** 团队 ADMIN+ 收件人列表（供知识维护工单等旁路复用；excludeUserId 为 null 时不排除）。 */
    public List<Long> resolveTeamAdmins(Long teamId) {
        return resolveReviewers(teamId, null);
    }

    /** 团队 ADMIN+ 收件人列表（排除发起人）。 */
    private List<Long> resolveReviewers(Long teamId, Long excludeUserId) {
        List<Long> result = new ArrayList<>();
        if (teamId == null) {
            return result;
        }
        List<TeamMemberEntity> members = teamRepository.listMembers(teamId);
        if (members == null) {
            return result;
        }
        for (TeamMemberEntity m : members) {
            MemberRole role = MemberRole.fromCodeOrNull(m.getMemberRole());
            if (role != null && role.isAdminPlus() && m.getUserId() != null
                    && !m.getUserId().equals(excludeUserId)) {
                result.add(m.getUserId());
            }
        }
        return result;
    }

    private Long resolveItemTeamId(KnowledgeItemEntity item) {
        if (item.getTeamId() != null) {
            return item.getTeamId();
        }
        return resolveKbTeamId(item.getKbId());
    }

    private Long resolveKbTeamId(Long kbId) {
        if (kbId == null) {
            return null;
        }
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        return kb == null ? null : kb.getTeamId();
    }

    private static Long firstNonNull(Long a, Long b) {
        return a != null ? a : b;
    }

    private static String shortTitle(String title) {
        return abbreviate(title, 40);
    }

    private static String abbreviate(String value, int max) {
        if (value == null || value.isBlank()) {
            return "(无标题)";
        }
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }
}
