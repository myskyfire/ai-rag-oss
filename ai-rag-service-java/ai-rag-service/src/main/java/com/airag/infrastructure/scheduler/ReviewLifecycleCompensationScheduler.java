package com.airag.infrastructure.scheduler;

import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.review.ReviewStatus;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.mapper.KnowledgeItemMapper;
import com.airag.infrastructure.repository.TaskRepository;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审批生命周期悬挂态补偿（阶段五）。
 *
 * <p>与 {@link TaskCompensationScheduler} 正交：本调度器只处理「审批态与入库态」的悬挂，
 * 不碰任务队列本身。覆盖两类：</p>
 * <ul>
 *   <li>{@code approved_pending_index} 超时仍未 published：若该 item 无活跃入库任务，
 *       判定为审批通过后下发失败/回调丢失，补下发入库（幂等由 enqueue 内部保证）；</li>
 *   <li>{@code in_review} 超时未审：仅告警（不自动审批），由通知/人工兜底，
 *       避免超时自动放行带来的质量风险。</li>
 * </ul>
 *
 * <p>默认开启；用 {@code rag.review.compensation-enabled=false} 关闭。
 * 阈值可配，默认待入库 10 分钟、待审 24 小时。</p>
 */
@Component
public class ReviewLifecycleCompensationScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReviewLifecycleCompensationScheduler.class);

    private final KnowledgeItemMapper itemMapper;
    private final TaskRepository taskRepository;
    private final KnowledgeItemDomainService domainService;

    @Value("${rag.review.compensation-enabled:true}")
    private boolean enabled = true;

    @Value("${rag.review.compensation.pending-index-stale-minutes:10}")
    private long pendingIndexStaleMinutes = 10;

    @Value("${rag.review.compensation.in-review-stale-hours:24}")
    private long inReviewStaleHours = 24;

    private static final int BATCH_LIMIT = 100;

    public ReviewLifecycleCompensationScheduler(KnowledgeItemMapper itemMapper,
                                                TaskRepository taskRepository,
                                                KnowledgeItemDomainService domainService) {
        this.itemMapper = itemMapper;
        this.taskRepository = taskRepository;
        this.domainService = domainService;
    }

    /**
     * 悬挂态一：已批准待入库但迟迟未发布的条目，补下发入库任务。
     * 每 2 分钟扫一次。只有确认该 item 无 pending/processing 任务时才补，避免重复下发。
     */
    @Scheduled(fixedDelay = 120_000, initialDelay = 60_000)
    public void compensateStuckPendingIndex() {
        if (!enabled) return;
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(pendingIndexStaleMinutes);
        List<KnowledgeItemEntity> stuck = itemMapper.selectList(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getReviewStatus, ReviewStatus.APPROVED_PENDING_INDEX.getCode())
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .lt(KnowledgeItemEntity::getUpdateTime, threshold)
                .last("LIMIT " + BATCH_LIMIT));
        if (stuck.isEmpty()) return;
        LOGGER.warn("【审批悬挂补偿】发现 {} 个 approved_pending_index 超时条目，尝试补下发", stuck.size());
        for (KnowledgeItemEntity item : stuck) {
            try {
                if (taskRepository.hasActiveTaskForItem(item.getId())) {
                    LOGGER.info("【审批悬挂补偿】条目已有活跃任务，跳过 | itemId={}", item.getId());
                    continue;
                }
                String taskCode = domainService.enqueueIngestForItem(item.getId());
                LOGGER.info("【审批悬挂补偿】已补下发入库 | itemId={} | taskCode={}", item.getId(), taskCode);
            } catch (RuntimeException e) {
                LOGGER.warn("【审批悬挂补偿】补下发失败，下轮重试 | itemId={} | reason={}",
                    item.getId(), e.getMessage());
            }
        }
    }

    /**
     * 悬挂态二：待审超时未处理，仅告警（不自动审批/放行）。
     * 每 10 分钟扫一次。超时阈值后由通知系统或人工介入，质量决策不自动化。
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 300_000)
    public void warnStuckInReview() {
        if (!enabled) return;
        LocalDateTime threshold = LocalDateTime.now().minusHours(inReviewStaleHours);
        List<KnowledgeItemEntity> stuck = itemMapper.selectList(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getReviewStatus, ReviewStatus.IN_REVIEW.getCode())
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .lt(KnowledgeItemEntity::getUpdateTime, threshold)
                .last("LIMIT " + BATCH_LIMIT));
        if (stuck.isEmpty()) return;
        // 逐条告警，便于运维按 itemId 定位；不自动跃迁状态。
        for (KnowledgeItemEntity item : stuck) {
            LOGGER.warn("【审批悬挂告警】条目待审超时 | itemId={} | kbId={} | title={} | updatedAt={}",
                item.getId(), item.getKbId(), item.getTitle(), item.getUpdateTime());
        }
        LOGGER.warn("【审批悬挂告警】本轮共 {} 个条目待审超过 {} 小时，请及时处理",
            stuck.size(), inReviewStaleHours);
    }
}
