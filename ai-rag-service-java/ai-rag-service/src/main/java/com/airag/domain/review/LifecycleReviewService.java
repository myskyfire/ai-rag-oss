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
 * <p>状态机（V2：审批与入库解耦，approved 为待入库中间态）：
 * <pre>
 *   draft --submit--> in_review --approve--> approved_pending_index --[入库成功]--> published --deprecate--> deprecated --archive--> archived
 *     ^                   |                           |                                              |
 *     |                   | reject(带意见)            | [入库失败] 停在待入库态，补偿重试              | restore
 *     +-------------------+                                                                          |
 *     +--------------------------------- restore -----------------------------------------------------+
 * </pre>
 * <p><b>关键不变量</b>：只有 {@code published} 可检索。审批通过只到 {@code approved_pending_index}，
 * 必须由入库回调（{@link #markIngestSucceeded}）推进到 {@code published}，
 * 从而保证「未审内容不烧 token、已批未入库内容不可检索」。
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

    public enum Action { SUBMIT, APPROVE, REJECT, DEPRECATE, ARCHIVE, RESTORE,
        /** 申请删除：published → pending_delete，待管理员裁决；审批前条目保留（仅退出检索）。 */
        REQUEST_DELETE,
        /** 驳回删除申请：pending_delete → published，恢复可见。批准删除不走本动作，直接物理删除入口。 */
        CANCEL_DELETE }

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
            // 审批通过先落 approved_pending_index（待入库），由入库回调推进到 published。
            case APPROVE -> current == ReviewStatus.IN_REVIEW ? ReviewStatus.APPROVED_PENDING_INDEX : null;
            case REJECT -> current == ReviewStatus.IN_REVIEW ? ReviewStatus.DRAFT : null;
            case DEPRECATE -> current == ReviewStatus.PUBLISHED ? ReviewStatus.DEPRECATED : null;
            case ARCHIVE -> current == ReviewStatus.DEPRECATED ? ReviewStatus.ARCHIVED : null;
            // restore: 弃用/归档都直接回到已发布（single-level 审批流，不回 intermediate 态）
            case RESTORE -> current == ReviewStatus.DEPRECATED || current == ReviewStatus.ARCHIVED
                    ? ReviewStatus.PUBLISHED : null;
            // 删除审批：申请删除仅在已发布态可发起；驳回删除申请回到已发布
            case REQUEST_DELETE -> current == ReviewStatus.PUBLISHED ? ReviewStatus.PENDING_DELETE : null;
            case CANCEL_DELETE -> current == ReviewStatus.PENDING_DELETE ? ReviewStatus.PUBLISHED : null;
        };
    }

    /**
     * 入库成功后将 approved_pending_index 推进到 published（CAS：仅当前为待入库态才生效）。
     *
     * <p>由任务回调（success 终态）或补偿任务调用。这是「已审批待入库 → 可检索」的唯一正规入口，
     * 保证 published 恒等于「已审批且已入库」。返回 true 表示本次调用完成了跃迁。</p>
     */
    public boolean markIngestSucceeded(Long itemId) {
        int rows = itemRepository.updateReviewStatus(
            itemId, ReviewStatus.APPROVED_PENDING_INDEX.getCode(), ReviewStatus.PUBLISHED.getCode(),
            null, null, null);
        if (rows > 0) {
            LOGGER.info("【生命周期审批】入库成功，approved_pending_index -> published | itemId={}", itemId);
        }
        return rows > 0;
    }

    /** 审核通过（APPROVE 动作）出站 Webhook；fail-open，不影响状态跃迁。 */
    private void publishApprovedEvent(KnowledgeItemEntity item, Action action,
                                      ReviewStatus target, String actor) {
        if (action != Action.APPROVE && action != Action.RESTORE) {
            return;
        }
        // APPROVE 现在落到 approved_pending_index（待入库），但「审核通过」事件语义不变，仍在此发出。
        // RESTORE 直接回到 published，同样发事件。
        if (target != ReviewStatus.APPROVED_PENDING_INDEX && target != ReviewStatus.PUBLISHED) {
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
