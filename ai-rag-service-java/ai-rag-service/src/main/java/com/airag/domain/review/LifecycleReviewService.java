package com.airag.domain.review;

import com.airag.application.webhook.WebhookEvent;
import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 知识生命周期审批状态机（P1-7，单级审批）。
 *
 * <p>状态机（与方案 §6.1 一致）：
 * <pre>
 *   draft --submit--> in_review --approve--> published --deprecate--> deprecated --archive--> archived
 *     ^                   |                                              |
 *     |                   | reject(带意见)                          restore
 *     +-------------------+                                              |
 *     +------------------------------- restore ---------------------------+
 * </pre>
 *
 * <p>设计取舍：
 * <ul>
 *   <li>默认关闭（{@code rag.review.enabled=false}）：关闭时所有操作拒绝并提示"审批流未启用"，
 *       不改变既有行为（存量条目 review_status=published，检索照常）。</li>
 *   <li>跃迁用 CAS（带 fromStatus 条件更新）：并发下只有一个成功，避免双审批。</li>
 *   <li>每次成功跃迁写审计留痕；留痕失败不回滚状态（best-effort，日志告警）。</li>
 *   <li>仅 published 可检索——检索侧由可选的 review-status 过滤器执行（另见接入）。</li>
 * </ul>
 */
@Service
public class LifecycleReviewService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LifecycleReviewService.class);

    @Value("${rag.review.enabled:false}")
    private boolean enabled = false;

    private final KnowledgeItemRepository itemRepository;
    private final ReviewAuditRepository auditRepository;
    private final WebhookEventPublisher webhookEventPublisher;

    public LifecycleReviewService(KnowledgeItemRepository itemRepository,
                                  ReviewAuditRepository auditRepository,
                                  WebhookEventPublisher webhookEventPublisher) {
        this.itemRepository = itemRepository;
        this.auditRepository = auditRepository;
        this.webhookEventPublisher = webhookEventPublisher;
    }

    public boolean isEnabled() { return enabled; }

    public enum Action { SUBMIT, APPROVE, REJECT, DEPRECATE, ARCHIVE, RESTORE }

    /** 跃迁结果。 */
    public record TransitionResult(boolean ok, String from, String to, String message) {
        public static TransitionResult fail(String message) {
            return new TransitionResult(false, null, null, message);
        }
    }

    /**
     * 执行状态跃迁：校验当前状态 → 计算目标状态 → CAS 更新 → 写留痕。
     *
     * @param item     条目（含当前 reviewStatus）
     * @param action   操作
     * @param actor    操作人 userId（字符串形式，写入审计）
     * @param comment  意见（reject 时必填）
     */
    public TransitionResult transition(KnowledgeItemEntity item, Action action, String actor, String comment) {
        if (!enabled) {
            return TransitionResult.fail("知识生命周期审批流未启用");
        }
        if (item == null) {
            return TransitionResult.fail("知识条目不存在");
        }
        ReviewStatus current = ReviewStatus.fromCode(item.getReviewStatus());
        ReviewStatus target = resolveTarget(current, action);
        if (target == null) {
            return TransitionResult.fail("当前状态(" + current.getLabel() + ")不允许执行 " + action);
        }
        if (action == Action.REJECT && (comment == null || comment.isBlank())) {
            return TransitionResult.fail("驳回必须填写意见");
        }

        LocalDateTime now = LocalDateTime.now();
        String reviewer = (action == Action.APPROVE || action == Action.REJECT) ? actor : item.getReviewer();
        LocalDateTime submittedAt = action == Action.SUBMIT ? now : null;
        String reviewerCode = reviewer == null ? null : reviewer;
        int rows = itemRepository.updateReviewStatus(item.getId(), current.getCode(), target.getCode(),
                reviewerCode, comment, submittedAt);
        if (rows == 0) {
            return TransitionResult.fail("状态已变更，请刷新后重试");
        }
        writeAudit(item.getId(), current, target, actor, action, comment);
        LOGGER.info("【生命周期审批】状态跃迁成功 | itemId={} | {} -> {} | action={} | actor={}",
            item.getId(), current.getCode(), target.getCode(), action, actor);
        publishApprovedEvent(item, action, target, actor);
        return new TransitionResult(true, current.getCode(), target.getCode(), null);
    }

    /** 状态机：返回该动作下的目标状态；不合法返回 null。 */
    ReviewStatus resolveTarget(ReviewStatus current, Action action) {
        if (action == null) return null;
        return switch (action) {
            case SUBMIT -> current == ReviewStatus.DRAFT ? ReviewStatus.IN_REVIEW : null;
            case APPROVE -> current == ReviewStatus.IN_REVIEW ? ReviewStatus.PUBLISHED : null;
            case REJECT -> current == ReviewStatus.IN_REVIEW ? ReviewStatus.DRAFT : null;
            case DEPRECATE -> current == ReviewStatus.PUBLISHED ? ReviewStatus.DEPRECATED : null;
            case ARCHIVE -> current == ReviewStatus.DEPRECATED ? ReviewStatus.ARCHIVED : null;
            // restore: 弃用/归档都直接回到已发布（single-level 审批流，不回 intermediate 态）
            case RESTORE -> current == ReviewStatus.DEPRECATED || current == ReviewStatus.ARCHIVED
                    ? ReviewStatus.PUBLISHED : null;
        };
    }

    /** 审核通过（进入 published）出站 Webhook；fail-open，不影响状态跃迁。 */
    private void publishApprovedEvent(KnowledgeItemEntity item, Action action,
                                      ReviewStatus target, String actor) {
        if (action != Action.APPROVE && action != Action.RESTORE) {
            return;
        }
        if (target != ReviewStatus.PUBLISHED) {
            return;
        }
        try {
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("itemId", item.getId());
            payload.put("title", item.getTitle());
            payload.put("reviewStatus", target.getCode());
            payload.put("actor", actor);
            webhookEventPublisher.publishWithTrace(WebhookEvent.REVIEW_APPROVED, payload);
        } catch (Exception e) {
            LOGGER.warn("【Webhook】审核事件发布失败（已降级）| itemId={} | msg={}", item.getId(), e.getMessage());
        }
    }

    private void writeAudit(Long itemId, ReviewStatus from, ReviewStatus to,
                            String actor, Action action, String comment) {
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setItemId(itemId);
            audit.setFromStatus(from.getCode());
            audit.setToStatus(to.getCode());
            audit.setActor(actor == null ? "unknown" : actor);
            audit.setAction(action.name().toLowerCase());
            audit.setComment(comment);
            auditRepository.save(audit);
        } catch (RuntimeException e) {
            // 留痕失败不回滚状态：状态已 CAS 成功，回滚会造成状态与留痕双不一致
            LOGGER.warn("【生命周期审批】审计留痕写入失败 | itemId={} | reason={}", itemId, e.getMessage());
        }
    }
}
