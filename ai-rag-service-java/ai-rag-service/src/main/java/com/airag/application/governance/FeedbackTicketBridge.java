package com.airag.application.governance;

import com.airag.domain.enums.FeedbackCategory;
import com.airag.domain.search.service.KnowledgeMaintenanceSignal;
import com.airag.infrastructure.entity.FeedbackLogEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 用户反馈 → 知识维护工单的桥接。
 *
 * <p>复用既有 {@code /rag/feedback} 提交链路与反馈运营队列，只把「内容过时 / 知识错误 /
 * 不安全内容」这三类需要负责人处理的严重反馈异步转为工单，不新建反馈表、不改变反馈分诊语义。</p>
 *
 * <p>无关联 {@code relatedItemId} 的反馈保留在反馈队列由管理员 triage（无法定位负责人，
 * 强行开单只会发给无效账号）；工单是否启用由 {@code KnowledgeMaintenanceTicketService} 的两个开关控制。</p>
 */
@Component
public class FeedbackTicketBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(FeedbackTicketBridge.class);

    private final KnowledgeItemRepository knowledgeItemRepository;
    private final KnowledgeMaintenanceTicketService ticketService;

    public FeedbackTicketBridge(KnowledgeItemRepository knowledgeItemRepository,
                                KnowledgeMaintenanceTicketService ticketService) {
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.ticketService = ticketService;
    }

    /** 在反馈成功入库后调用；全程 fail-soft，不影响反馈提交响应。 */
    public void onFeedbackSubmitted(FeedbackLogEntity feedback) {
        if (feedback == null || feedback.getRelatedItemId() == null) {
            return;
        }
        FeedbackCategory category = FeedbackCategory.fromCode(feedback.getCategory());
        String issueType = switch (category) {
            case STALE -> KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE;
            case INCORRECT -> KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_INCORRECT;
            case UNSAFE -> KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_UNSAFE;
            default -> null;
        };
        if (issueType == null) {
            return;
        }
        try {
            KnowledgeItemEntity item = knowledgeItemRepository.findById(feedback.getRelatedItemId());
            if (item == null) {
                return;
            }
            String reason = "用户反馈：" + category.getLabel()
                    + (feedback.getFeedbackText() == null || feedback.getFeedbackText().isBlank()
                        ? "" : "（" + sanitize(feedback.getFeedbackText(), 120) + "）");
            ticketService.acceptFeedback(new KnowledgeMaintenanceSignal(
                    issueType,
                    feedback.getRelatedItemId(),
                    null,
                    item.getKbId(),
                    reason,
                    null,
                    KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK,
                    feedback.getId(),
                    feedback.getUserId()));
        } catch (Exception e) {
            LOGGER.warn("【反馈转工单】桥接失败（已降级）| feedbackId={} | itemId={} | msg={}",
                    feedback.getId(), feedback.getRelatedItemId(), e.getMessage());
        }
    }

    private static String sanitize(String text, int max) {
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "...";
    }
}
