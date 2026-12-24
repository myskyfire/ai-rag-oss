package com.airag.application.governance;

import com.airag.application.notification.NotificationMessage;
import com.airag.application.notification.NotificationService;
import com.airag.application.notification.ReviewNotificationHelper;
import com.airag.domain.search.port.KnowledgeMaintenanceSink;
import com.airag.domain.search.service.KnowledgeMaintenanceSignal;
import com.airag.domain.search.service.SourceAuthorityArbiter;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.KnowledgeMaintenanceTicketEntity;
import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.KnowledgeMaintenanceTicketRepository;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 知识维护工单服务（查询懒触发的异步出口）。
 *
 * <p>只处理检索链路产出的低敏维护信号，经幂等去重闸门后为文档负责人开单并发站内信。
 * 全程 fail-soft，且实际处理交给 daemon 线程池，绝不影响检索延迟与可用性。</p>
 *
 * <p>负责人解析三级兜底：{@code ext_attrs.owner}（数字 userId）→ {@code kb_item.owner_id}
 * → {@code kb.owner_id} → 团队 ADMIN+。通知正文只含标题、原因与低敏摘要，不含 chunk 正文。</p>
 */
@Component
public class KnowledgeMaintenanceTicketService implements KnowledgeMaintenanceSink {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeMaintenanceTicketService.class);

    private final KnowledgeMaintenanceTicketRepository ticketRepository;
    private final NotificationService notificationService;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ReviewNotificationHelper reviewNotificationHelper;

    @Value("${rag.governance.ticket.enabled:false}")
    private boolean enabled;

    @Value("${rag.governance.ticket.feedback-enabled:false}")
    private boolean feedbackEnabled;

    @Value("${rag.governance.ticket.cooldown-days:7}")
    private int cooldownDays;

    /** daemon 线程池：不阻塞 JVM 退出，语义与 WebhookDeliveryListener 一致。 */
    private final java.util.concurrent.ExecutorService executor =
            java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "knowledge-maintenance");
                t.setDaemon(true);
                return t;
            });

    public KnowledgeMaintenanceTicketService(KnowledgeMaintenanceTicketRepository ticketRepository,
                                             NotificationService notificationService,
                                             KnowledgeItemRepository knowledgeItemRepository,
                                             KnowledgeBaseRepository knowledgeBaseRepository,
                                             ReviewNotificationHelper reviewNotificationHelper) {
        this.ticketRepository = ticketRepository;
        this.notificationService = notificationService;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.reviewNotificationHelper = reviewNotificationHelper;
    }

    @Override
    public void accept(List<KnowledgeMaintenanceSignal> signals) {
        if (!enabled || signals == null || signals.isEmpty()) {
            return;
        }
        for (KnowledgeMaintenanceSignal signal : signals) {
            if (signal == null || signal.itemId() == null) {
                continue;
            }
            try {
                executor.submit(() -> processSafely(signal));
            } catch (RuntimeException e) {
                LOGGER.warn("【知识维护工单】异步提交失败（已降级）| itemId={} | msg={}",
                        signal.itemId(), e.getMessage());
            }
        }
    }

    /**
     * 用户反馈严重问题异步开单入口：与查询懒触发共用同一幂等与通知闸门，
     * 但受独立开关 {@code rag.governance.ticket.feedback-enabled} 控制，且立即返回不影响反馈提交延迟。
     */
    public void acceptFeedback(KnowledgeMaintenanceSignal signal) {
        if (!enabled || !feedbackEnabled || signal == null || signal.itemId() == null) {
            return;
        }
        try {
            executor.submit(() -> processSafely(signal));
        } catch (RuntimeException e) {
            LOGGER.warn("【知识维护工单】反馈开单异步提交失败（已降级）| itemId={} | msg={}",
                    signal.itemId(), e.getMessage());
        }
    }

    /** 同步处理单条信号，供单测直接验证；任何异常都吞掉并记日志。 */
    public boolean process(KnowledgeMaintenanceSignal signal) {
        if (signal == null || signal.itemId() == null || signal.issueType() == null) {
            return false;
        }
        String source = signal.source() == null || signal.source().isBlank()
                ? KnowledgeMaintenanceSignal.SOURCE_QUERY_LAZY : signal.source();
        String dedupKey = source + ":" + signal.issueType() + ":" + signal.itemId() + ":"
                + (signal.relatedItemId() == null ? 0 : signal.relatedItemId());
        KnowledgeMaintenanceTicketEntity existing = ticketRepository.findByDedupKey(dedupKey);
        if (existing != null) {
            if (KnowledgeMaintenanceTicketEntity.STATUS_OPEN.equals(existing.getStatus())) {
                return false;
            }
            LocalDateTime updatedAt = existing.getUpdatedAt();
            if (updatedAt != null && cooldownDays > 0
                    && ChronoUnit.DAYS.between(updatedAt, LocalDateTime.now()) < cooldownDays) {
                return false;
            }
        }

        KnowledgeItemEntity item = knowledgeItemRepository.findById(signal.itemId());
        if (item == null) {
            return false;
        }
        List<Long> recipients = resolveRecipients(item, signal.issueType());
        if (recipients.isEmpty()) {
            LOGGER.warn("【知识维护工单】未找到负责人，跳过开单 | issueType={} | itemId={}",
                    signal.issueType(), signal.itemId());
            return false;
        }

        KnowledgeMaintenanceTicketEntity ticket = new KnowledgeMaintenanceTicketEntity();
        ticket.setDedupKey(dedupKey);
        ticket.setIssueType(signal.issueType());
        ticket.setKbId(signal.kbId() != null ? signal.kbId() : item.getKbId());
        ticket.setItemId(signal.itemId());
        ticket.setRelatedItemId(signal.relatedItemId());
        ticket.setStatus(KnowledgeMaintenanceTicketEntity.STATUS_OPEN);
        ticket.setReason(signal.reason() == null ? null : truncate(signal.reason(), 500));
        ticket.setSource(source);
        ticket.setFeedbackId(signal.feedbackId());
        ticket.setReportedBy(signal.reportedBy());
        ticket.setCreatedAt(LocalDateTime.now());
        if (ticketRepository.insertIgnore(ticket) == null) {
            return false;
        }

        String title = shortTitle(item.getTitle());
        String content = "文档「" + title + "」" + (signal.reason() == null ? "需要人工核对" : signal.reason());
        if (signal.evidence() != null && !signal.evidence().isBlank()) {
            content += "（" + truncate(signal.evidence(), 120) + "）";
        }
        try {
            notificationService.send(NotificationMessage.builder()
                    .recipients(recipients)
                    .type(notificationType(signal.issueType()))
                    .title("知识维护待办：" + title)
                    .content(truncate(content, 500))
                    .resourceType(NotificationEntity.RESOURCE_ITEM)
                    .resourceId(signal.itemId())
                    .link("/platform/maintenance-tickets")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【知识维护工单】站内信投递失败（已降级）| issueType={} | itemId={} | msg={}",
                    signal.issueType(), signal.itemId(), e.getMessage());
        }
        return true;
    }

    private void processSafely(KnowledgeMaintenanceSignal signal) {
        try {
            process(signal);
        } catch (Exception e) {
            LOGGER.warn("【知识维护工单】处理失败（已降级）| issueType={} | itemId={} | msg={}",
                    signal.issueType(), signal.itemId(), e.getMessage());
        }
    }

    private List<Long> resolveRecipients(KnowledgeItemEntity item, String issueType) {
        // 不安全内容属合规问题：直接交团队管理员，不交文档 owner 自行处理
        if (KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_UNSAFE.equals(issueType)) {
            Long teamId = item.getTeamId();
            if (teamId == null && item.getKbId() != null) {
                KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(item.getKbId());
                teamId = kb == null ? null : kb.getTeamId();
            }
            if (teamId != null && reviewNotificationHelper != null) {
                List<Long> admins = reviewNotificationHelper.resolveTeamAdmins(teamId);
                if (admins != null && !admins.isEmpty()) {
                    return new ArrayList<>(new LinkedHashSet<>(admins));
                }
            }
            return List.of();
        }
        String ownerAttr = SourceAuthorityArbiter.readOwner(item.getExtAttrs());
        if (ownerAttr != null) {
            try {
                return List.of(Long.valueOf(ownerAttr));
            } catch (NumberFormatException ignored) {
                // 外部账号名暂不做身份映射，继续走后续兜底
            }
        }
        if (item.getOwnerId() != null) {
            return List.of(item.getOwnerId());
        }
        if (item.getKbId() != null) {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(item.getKbId());
            if (kb != null && kb.getOwnerId() != null) {
                return List.of(kb.getOwnerId());
            }
        }
        if (item.getTeamId() != null && reviewNotificationHelper != null) {
            List<Long> admins = reviewNotificationHelper.resolveTeamAdmins(item.getTeamId());
            if (admins != null && !admins.isEmpty()) {
                return new ArrayList<>(new LinkedHashSet<>(admins));
            }
        }
        return List.of();
    }

    private static String notificationType(String issueType) {
        return switch (issueType) {
            case KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE -> NotificationEntity.TYPE_KNOWLEDGE_STALE;
            case KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_AGING -> NotificationEntity.TYPE_KNOWLEDGE_AGING;
            case KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_CONFLICT -> NotificationEntity.TYPE_KNOWLEDGE_CONFLICT;
            case KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_INCORRECT -> NotificationEntity.TYPE_KNOWLEDGE_INCORRECT;
            case KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_UNSAFE -> NotificationEntity.TYPE_KNOWLEDGE_UNSAFE;
            default -> NotificationEntity.TYPE_KNOWLEDGE_STALE;
        };
    }

    private static String shortTitle(String title) {
        if (title == null || title.isBlank()) {
            return "未命名文档";
        }
        return truncate(title, 60);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
