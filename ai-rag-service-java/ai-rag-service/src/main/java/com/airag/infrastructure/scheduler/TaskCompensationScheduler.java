package com.airag.infrastructure.scheduler;

import com.airag.domain.retention.RetentionRunResult;
import com.airag.domain.retention.RetentionService;
import com.airag.domain.task.service.TaskConverter;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.IndexOutboxEventEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ReplicaCompensationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReplicaCompensationRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import com.airag.infrastructure.repository.TaskRepository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 增强版任务补偿调度器 —— Outbox 消费 + 补偿重放 + 一致性巡检 + 失败重试。
 *
 * <p>设计依据：RAG索引双写一致性与可靠性设计文档 §8-§13。</p>
 *
 * <h3>调度规则</h3>
 * <ul>
 *   <li>每 30 秒消费 Outbox 事件 → 调 Python notifyTask</li>
 *   <li>每 60 秒重试失败的 Outbox 事件 → 重置为可重试状态</li>
 *   <li>每 60 秒扫描 pending > 2 分钟 → 抢占并重新触发 Python</li>
 *   <li>每 120 秒扫描 processing > 5 分钟 → 调 Python recover API 回收</li>
 *   <li>每 180 秒自愈检查 → 回调失败但 Python 侧已完成的 processing 任务</li>
 *   <li>每 180 秒失败任务重试 → retry_count < 3 的 failed 任务重置并重新触发</li>
 *   <li>每 300 秒一致性巡检 → POST Python reconcile API 做实打实计数对比，不一致创建 reindex</li>
 * </ul>
 *
 * @author Copilot
 * @since 2026-06-27
 */
@Component
public class TaskCompensationScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskCompensationScheduler.class);

    private static final long PENDING_STALE_MINUTES = 2;
    private static final long PROCESSING_STALE_MINUTES = 5;
    private static final int RECOVER_TIMEOUT_SECONDS = 300;
    private static final int OUTBOX_BATCH_SIZE = 20;
    private static final int RETRY_MAX_COUNT = 3;
    /** 永久失败错误码：不重试，由死信清扫器落库（与 Python RetryPolicy 保持一致）。 */
    private static final java.util.Set<String> PERMANENT_ERROR_CODES = java.util.Set.of(
            "SOURCE_CONTENT_MISSING", "QUOTA_EXHAUSTED", "CONTENT_VIOLATION",
            "UNPARSEABLE_FORMAT", "INVALID_CREDENTIALS");
    private static final int RECONCILE_BATCH_SIZE = 50;
    private static final long NEO4J_COMPENSATION_RETRY_DELAY_SECONDS = 300;
    /** processing 失联回收阈值：超过此时长的 processing 记录视为进程崩溃，重置回 pending */
    private static final long NEO4J_COMPENSATION_LEASE_SECONDS = 600;
    private static final int STRUCTURED_SOURCE_ANCHOR_RECOVERY_BATCH_SIZE = 20;
    private static final int STRUCTURED_SOURCE_ANCHOR_RECOVERY_MAX_RETRIES = 3;
    private static final long STRUCTURED_SOURCE_ANCHOR_RECOVERY_LEASE_SECONDS = 600;
    private static final long STRUCTURED_SOURCE_ANCHOR_RECOVERY_RETRY_DELAY_SECONDS = 300;

    private final TaskRepository taskRepository;
    private final KnowledgeItemRepository itemRepository;
    private final KnowledgeBaseRepository kbRepository;
    private final IndexOutboxEventRepository outboxEventRepository;
    private final PythonServiceGateway pythonGateway;
    private final DataSourceRepository dataSourceRepository;
    private final ReplicaCompensationRepository compensationRepository;
    private final StructuredSourcePublicationRepository structuredSourcePublicationRepository;
    private final RelationshipSourceUseCase relationshipSourceUseCase;
    private final RetentionService retentionService;
    private final ObjectMapper objectMapper;

    @Value("${ai-rag.consistency.reconcile-enabled:true}")
    private boolean reconcileEnabled;

    /**
     * 一致性巡检的 id 游标：每轮从上次扫到的最后一条继续，扫到末尾后重置回头部。
     * 仅内存态（重启从头部开始，可接受）；保证条目数超过单轮批量时尾部不被饿死。
     */
    private volatile Long reconcileCursor = null;

    public TaskCompensationScheduler(
        TaskRepository taskRepository,
        KnowledgeItemRepository itemRepository,
        KnowledgeBaseRepository kbRepository,
        IndexOutboxEventRepository outboxEventRepository,
        PythonServiceGateway pythonGateway,
        DataSourceRepository dataSourceRepository,
        ReplicaCompensationRepository compensationRepository,
        StructuredSourcePublicationRepository structuredSourcePublicationRepository,
        RelationshipSourceUseCase relationshipSourceUseCase,
        RetentionService retentionService,
        ObjectMapper objectMapper
    ) {
        this.taskRepository = taskRepository;
        this.itemRepository = itemRepository;
        this.kbRepository = kbRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.pythonGateway = pythonGateway;
        this.dataSourceRepository = dataSourceRepository;
        this.compensationRepository = compensationRepository;
        this.structuredSourcePublicationRepository = structuredSourcePublicationRepository;
        this.relationshipSourceUseCase = relationshipSourceUseCase;
        this.retentionService = retentionService;
        this.objectMapper = objectMapper;
    }

    /**
     * 消费 Outbox 待分发事件。
     *
     * <p>每 30 秒从 {@code kb_index_outbox_event} 表拉取 pending 事件，逐条分发触发 Python 任务。
     * 设计依据：{@code RAG索引双写一致性与可靠性设计文档 §6-§8}。</p>
     */
    @Scheduled(fixedDelay = 30_000, initialDelay = 15_000)
    public void consumeOutboxEvents() {
        List<IndexOutboxEventEntity> events = outboxEventRepository.findPendingEvents(OUTBOX_BATCH_SIZE);
        if (events.isEmpty()) {
            return;
        }
        LOGGER.info("Outbox consumer: found {} pending events", events.size());
        for (IndexOutboxEventEntity event : events) {
            try {
                dispatchOneOutboxEvent(event);
            } catch (Exception e) {
                LOGGER.warn("Outbox dispatch failed for event eventCode={}", event.getEventCode(), e);
            }
        }
    }

    private void dispatchOneOutboxEvent(IndexOutboxEventEntity event) {
        // marked as dispatched to avoid re-processing by concurrent scheduler instances
        int marked = outboxEventRepository.markDispatched(event.getId());
        if (marked == 0) {
            return; // already claimed by another instance
        }

        // 通过现有 notifyTask 通道触发 Python，事件类型作为 task_type 前缀
        // 实际执行: 查找该 aggregate_id 对应的最近 task，notify 它
        try {
            TaskEntity task = taskRepository.findLatestTaskForItem(event.getAggregateId());
            if (task != null && ("pending".equals(task.getTaskStatus().getCode()) || "failed".equals(task.getTaskStatus().getCode()))) {
                if ("failed".equals(task.getTaskStatus().getCode())) {
                    taskRepository.resetToRetry(task.getTaskCode());
                }
                pythonGateway.notifyTask(task.getTaskCode());
                outboxEventRepository.markCompleted(event.getId());
                LOGGER.info("Outbox event dispatched: eventCode={}, taskCode={}", event.getEventCode(), task.getTaskCode());
            } else {
                // 无对应 pending/failed task，标记完成（可能已被其他流程处理）
                outboxEventRepository.markCompleted(event.getId());
                LOGGER.info("Outbox event completed (no active task): eventCode={}", event.getEventCode());
            }
        } catch (Exception e) {
            outboxEventRepository.markFailed(event.getId(), e.getMessage());
            LOGGER.warn("Outbox event failed: eventCode={}", event.getEventCode(), e);
        }
    }

    /**
     * 重试失败的 Outbox 事件。
     *
     * <p>每 60 秒扫描 {@code dispatch_status=failed} 的事件，重置为可重试状态。</p>
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000)
    public void retryFailedOutboxEvents() {
        List<IndexOutboxEventEntity> retryable = outboxEventRepository.findRetryableEvents(20);
        if (retryable.isEmpty()) {
            return;
        }
        LOGGER.info("Retrying {} failed outbox events", retryable.size());
        for (IndexOutboxEventEntity event : retryable) {
            outboxEventRepository.resetToRetry(event.getId());
            LOGGER.info("Reset outbox event to retry: eventCode={}", event.getEventCode());
        }
    }

    /**
     * 补偿长时间卡在 pending 状态的任务。
     *
     * <p>每 60 秒扫描超过 {@value #PENDING_STALE_MINUTES} 分钟未处理的 pending 任务，抢占并重新通知 Python。</p>
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void compensateStalePendingTasks() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(PENDING_STALE_MINUTES);
        List<TaskEntity> staleTasks = taskRepository.findStalePendingTasks(threshold);
        if (staleTasks.isEmpty()) {
            return;
        }
        LOGGER.info("Found {} stale pending tasks, attempting compensation", staleTasks.size());
        for (TaskEntity task : staleTasks) {
            try {
                compensateOnePending(task);
            } catch (Exception e) {
                LOGGER.warn("Compensation failed for pending task taskCode={}", task.getTaskCode(), e);
            }
        }
    }

    /**
     * 扫描长时间卡在 processing 的任务，调 Python recover API 回收。
     * Python 端根据 heartbeat 超时自动标记 failed，并处理重试逻辑。
     */
    @Scheduled(fixedDelay = 120_000, initialDelay = 60_000)
    public void recoverStaleProcessingTasks() {
        try {
            List<Map<String, Object>> recovered = pythonGateway.recoverStaleTasks(RECOVER_TIMEOUT_SECONDS);
            if (!recovered.isEmpty()) {
                LOGGER.info("Recovered {} stale processing tasks via Python", recovered.size());
                for (Map<String, Object> item : recovered) {
                    String taskCode = String.valueOf(item.getOrDefault("taskCode", ""));
                    String taskStatus = String.valueOf(item.getOrDefault("taskStatus", ""));
                    LOGGER.info("Recovered task taskCode={}, taskStatus={}", taskCode, taskStatus);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Python recoverStaleTasks call failed, will retry next cycle", e);
        }
    }

    /**
     * 自愈检查：回调失败但 Python 实际已完成的任务。
     * <p>
     * 场景：Python side ingest 成功（chunks 已写 Qdrant/ES），但回调 Java 失败（网络/404等），
     * 导致任务卡在 processing 状态。此时通过检查知识对象的 actual_chunks 数和 kb_chunk
     * 表记录判定任务是否实际成功。
     * </p>
     */
    @Scheduled(fixedDelay = 180_000, initialDelay = 90_000)
    public void selfHealCallbackFailures() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(PROCESSING_STALE_MINUTES);
        List<TaskEntity> staleTasks = taskRepository.findStaleProcessingTasks(threshold);
        if (staleTasks.isEmpty()) {
            return;
        }
        LOGGER.info("Self-heal check: found {} tasks in processing state, checking actual status", staleTasks.size());
        for (TaskEntity task : staleTasks) {
            try {
                selfHealOne(task);
            } catch (Exception e) {
                LOGGER.warn("Self-heal check failed for taskCode={}", task.getTaskCode(), e);
            }
        }
    }

    private void selfHealOne(TaskEntity task) {
        if (task.getItemId() == null) {
            return;
        }
        KnowledgeItemEntity item = itemRepository.findById(task.getItemId());
        if (item == null) {
            return;
        }
        String vectorStatus = item.getVectorStatus();
        boolean vectorDone = "completed".equals(vectorStatus) || "success".equals(vectorStatus);

        if (vectorDone) {
            LOGGER.info(
                "Self-heal: task taskCode={} appears completed, marking success. vectorStatus={}",
                task.getTaskCode(), vectorStatus
            );
            taskRepository.markTaskCompleted(task.getTaskCode());
        }
    }

    /**
     * 自动重试失败任务。
     *
     * <p>每 180 秒扫描 {@code retry_count < 3} 的 failed 任务，重置为 retry 并重新通知 Python。</p>
     */
    @Scheduled(fixedDelay = 180_000, initialDelay = 120_000)
    public void retryFailedTasks() {
        List<TaskEntity> failedTasks = taskRepository.findRetryableFailedTasks(RETRY_MAX_COUNT, 20);
        if (failedTasks.isEmpty()) {
            return;
        }
        LOGGER.info("Auto-retry: found {} failed tasks eligible for retry", failedTasks.size());
        for (TaskEntity task : failedTasks) {
            // 永久失败不重试（转由死信清扫器落 kb_task_dead_letter），避免限流/额度耗尽时空转
            if (PERMANENT_ERROR_CODES.contains(task.getErrorCode())) {
                LOGGER.info("Auto-retry skipped (permanent failure) | taskCode={} | errorCode={}",
                        task.getTaskCode(), task.getErrorCode());
                continue;
            }
            try {
                taskRepository.resetToRetry(task.getTaskCode());
                pythonGateway.notifyTask(task.getTaskCode());
                LOGGER.info("Auto-retry triggered for task taskCode={}, retryCount={}",
                    task.getTaskCode(), task.getRetryCount());
            } catch (Exception e) {
                LOGGER.warn("Auto-retry notify failed for taskCode={}", task.getTaskCode(), e);
            }
        }
    }

    /**
     * 一致性巡检：逐 item 调用 Python reconcile API 对比三端计数。
     *
     * <p>每 300 秒执行。发现不一致时自动创建 reindex 任务修复。设计依据：
     * {@code RAG索引双写一致性与可靠性设计文档 §13.4}。</p>
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 180_000)
    public void reconcilationCheck() {
        if (!reconcileEnabled) {
            return;
        }
        // 1. 按 id 游标轮转扫描 vector_status=success 但可能 ES/Qdrant 缺失的 items
        List<KnowledgeItemEntity> items = findItemsToReconcile();
        if (items.isEmpty()) {
            return;
        }
        // 记录本轮扫到的最后一条 id：下一轮从其后继续，扫到末尾由 findItemsToReconcile 重置
        reconcileCursor = items.get(items.size() - 1).getId();
        LOGGER.info("Reconciliation check: scanning {} items for index consistency (afterId={})",
            items.size(), items.get(0).getId());

        // 2. 批量调 Python reconcile API（计数 + chunk_id 集合级对比）
        List<Long> idsToFix = new ArrayList<>();
        int batchSize = RECONCILE_BATCH_SIZE;
        for (int i = 0; i < items.size(); i += batchSize) {
            int end = Math.min(i + batchSize, items.size());
            List<KnowledgeItemEntity> batch = items.subList(i, end);
            List<Long> inconsistent = reconcileBatch(batch);
            idsToFix.addAll(inconsistent);
        }

        // 3. 对不一致的 items 创建 reindex 任务（跳过已有活跃任务的 item）
        if (!idsToFix.isEmpty()) {
            LOGGER.warn("Reconciliation: found {} items with inconsistent replicas", idsToFix.size());
            for (Long itemId : idsToFix) {
                try {
                    // 避免重复创建：已有 pending/processing 任务则跳过
                    if (taskRepository.hasActiveTaskForItem(itemId)) {
                        LOGGER.info("Reconciliation: skip itemId={}, active task already exists", itemId);
                        continue;
                    }
                    KnowledgeItemEntity item = itemRepository.findById(itemId);
                    if (item != null) {
                        Long kbId = item.getKbId();
                        String configJson = kbRepository.getConfigSnapshot(kbId);
                        TaskEntity task = taskRepository.createReindexTask(itemId, item.getFileId(), kbId, configJson);
                        pythonGateway.notifyTask(task.getTaskCode());
                        LOGGER.info("Reconciliation: reindex task created for itemId={}, taskCode={}",
                            itemId, task.getTaskCode());
                    }
                } catch (Exception e) {
                    LOGGER.warn("Reconciliation: failed to trigger reindex for itemId={}", itemId, e);
                }
            }
        }
    }

    /**
     * 查找需要巡检的 items：既有 chunk 且 index_status/vector_status = success。
     * 按 id 游标轮转；游标已到末尾（本轮无数据）时重置为空，下一轮从头开始。
     */
    private List<KnowledgeItemEntity> findItemsToReconcile() {
        List<KnowledgeItemEntity> items =
            itemRepository.findItemsNeedingReconcileAfter(reconcileCursor, RECONCILE_BATCH_SIZE);
        if (items == null || items.isEmpty()) {
            if (reconcileCursor != null) {
                LOGGER.info("Reconciliation: cursor reached end (afterId={}), reset to head next round", reconcileCursor);
                reconcileCursor = null;
            }
            return List.of();
        }
        return items;
    }

    /**
     * 批量调 Python reconcile/single API 对比单个 item 的三方一致性。
     * 返回不一致的 item ID 列表。
     */
    private List<Long> reconcileBatch(List<KnowledgeItemEntity> items) {
        List<Long> inconsistentIds = new ArrayList<>();
        for (KnowledgeItemEntity item : items) {
            try {
                Map<String, Object> result = pythonGateway.reconcileSingleItem(item.getId());
                if (result == null) {
                    continue;
                }
                boolean consistent = Boolean.TRUE.equals(result.get("consistent"));
                if (!consistent) {
                    Long mysqlChunks = toLong(result.get("mysql_chunks"));
                    Long esDocs = toLong(result.get("opensearch_docs"));
                    Long qdrantPoints = toLong(result.get("qdrant_points"));
                    LOGGER.warn(
                        "Reconciliation: itemId={} inconsistent: MySQL={}, ES={}, Qdrant={}, " +
                            "setLevelChecked={}, missingInEs={}, extraInEs={}, missingInVector={}, extraInVector={}",
                        item.getId(), mysqlChunks, esDocs, qdrantPoints,
                        result.get("set_level_checked"),
                        result.get("missing_in_es"), result.get("extra_in_es"),
                        result.get("missing_in_vector"), result.get("extra_in_vector")
                    );
                    inconsistentIds.add(item.getId());
                }
            } catch (Exception e) {
                LOGGER.warn("Reconciliation: Python call failed for itemId={}", item.getId(), e);
            }
        }
        return inconsistentIds;
    }

    private Long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return 0L;
    }

    /**
     * 仅在正文全部完成后，对已写入的声明关系做 Chunk 补锚。
     *
     * <p>该任务与普通 {@code kb_task} 重试完全隔离：只使用持久化的受控 manifest，
     * 不创建正文任务、不重建索引、不触碰 inferred 图，也不替换声明实体或声明关系。</p>
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 240_000)
    public void reconcileStructuredSourceAnchors() {
        LocalDateTime now = LocalDateTime.now();
        List<StructuredSourcePublicationEntity> candidates =
                structuredSourcePublicationRepository.findGraphRecoveryCandidates(
                        now, STRUCTURED_SOURCE_ANCHOR_RECOVERY_BATCH_SIZE);
        if (candidates.isEmpty()) {
            return;
        }
        LOGGER.info("Structured source anchor recovery: found {} candidates", candidates.size());
        for (StructuredSourcePublicationEntity publication : candidates) {
            recoverStructuredSourceAnchor(publication, now);
        }
    }

    /**
     * 认领单个发布的图恢复租约，并按首次失败原因选择恢复方式。
     *
     * <p>首次声明关系同步失败时才完整重放受控 manifest；关系已同步但锚点未完成时仅重建
     * declared {@code MENTIONED_IN} 边。两种方式均不触碰 inferred 图、其他来源或检索索引。</p>
     *
     * @param publication 待恢复发布记录
     * @param now 当前调度时间
     */
    @SuppressWarnings("unchecked")
    private void recoverStructuredSourceAnchor(StructuredSourcePublicationEntity publication, LocalDateTime now) {
        if (!structuredSourcePublicationRepository.claimGraphRecoveryLease(
                publication.getId(), now, now.plusSeconds(STRUCTURED_SOURCE_ANCHOR_RECOVERY_LEASE_SECONDS))) {
            return;
        }
        try {
            Map<String, Object> manifest = objectMapper.readValue(publication.getManifestJson(), Map.class);
            boolean replayFullSync = "failed".equals(publication.getRelationshipStatus());
            Map<String, Object> report;
            if (replayFullSync) {
                RelationshipSyncRunContext runContext = RelationshipSyncRunContext.create(TraceIdHolder.getOrCreate());
                report = pythonGateway.syncRelationshipSource(manifest, false, runContext);
                relationshipSourceUseCase.record(publication.getKbId(), manifest, report, runContext);
            } else {
                // 补锚不是关系源全量同步，不写入 full-sync 历史。
                report = pythonGateway.reanchorRelationshipSource(manifest);
            }
            if (Boolean.TRUE.equals(report.get("accepted"))
                    && integerValue(report.get("unanchored_entities")) == 0) {
                publication.setRelationshipStatus("synced");
                publication.setAnchorStatus("synced");
                publication.setPublicationStatus("accepted");
                publication.setGraphNextRetryAt(null);
                publication.setGraphLeaseUntil(null);
                publication.setCompletedAt(now);
                structuredSourcePublicationRepository.update(publication);
                LOGGER.info("Structured source anchor recovery completed: publicationId={}", publication.getId());
                return;
            }
            scheduleStructuredSourceAnchorRetry(publication, report, now);
        } catch (Exception e) {
            Map<String, Object> failure = new LinkedHashMap<>();
            failure.put("errors", List.of("relationship source reanchor failed"));
            scheduleStructuredSourceAnchorRetry(publication, failure, now);
            LOGGER.warn("Structured source anchor recovery failed: publicationId={}", publication.getId(), e);
        }
    }

    /**
     * 持久化失败后的有限退避状态，并释放本轮恢复租约。
     *
     * <p>重试耗尽仅将声明图锚点标记为失败、整体发布保持 {@code partial}；已成功完成的正文任务
     * 不会被回退或标记失败。</p>
     *
     * @param publication 当前发布记录
     * @param report 图服务返回的受控错误报告
     * @param now 当前调度时间
     */
    private void scheduleStructuredSourceAnchorRetry(
            StructuredSourcePublicationEntity publication, Map<String, Object> report, LocalDateTime now) {
        int nextRetryCount = (publication.getGraphRetryCount() == null ? 0 : publication.getGraphRetryCount()) + 1;
        publication.setGraphRetryCount(nextRetryCount);
        publication.setRelationshipStatus("failed".equals(publication.getRelationshipStatus()) ? "failed" : "synced");
        publication.setGraphLeaseUntil(null);
        publication.setErrorSummary(relationshipErrorSummary(report));
        if (nextRetryCount >= STRUCTURED_SOURCE_ANCHOR_RECOVERY_MAX_RETRIES) {
            publication.setAnchorStatus("failed");
            publication.setPublicationStatus("partial");
            publication.setGraphNextRetryAt(null);
            LOGGER.warn("Structured source anchor recovery exhausted: publicationId={} retryCount={}",
                    publication.getId(), nextRetryCount);
        } else {
            publication.setAnchorStatus("partial");
            publication.setPublicationStatus("partial");
            publication.setGraphNextRetryAt(now.plusSeconds(STRUCTURED_SOURCE_ANCHOR_RECOVERY_RETRY_DELAY_SECONDS));
        }
        structuredSourcePublicationRepository.update(publication);
    }

    private int integerValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private String relationshipErrorSummary(Map<String, Object> report) {
        Object errors = report.get("errors");
        String summary = errors instanceof List<?> && !((List<?>) errors).isEmpty()
                ? String.valueOf(((List<?>) errors).get(0))
                : "declared entity anchors are not complete";
        return summary.substring(0, Math.min(summary.length(), 1000));
    }

    /**
     * Neo4j 图删除补偿对账：扫描可重放的 neo4j 补偿记录并同步重放删除。
     *
     * <p>每 300 秒执行一次。Neo4j 图清理在删除任务内已做局部重试，重试仍失败会写入
     * {@code kb_replica_compensation}（replica_type=neo4j）。本任务同步重放：
     * 成功标记 resolved；失败但未达重试上限时重置为 pending 并安排下次重试，
     * 达到上限后才标记为最终 failed。</p>
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 240_000)
    public void reconcileNeo4jCompensations() {
        // 先回收因进程崩溃而永久卡在 processing 的记录，避免补偿被遗弃
        int reclaimed = compensationRepository.reclaimStaleProcessing("neo4j",
            LocalDateTime.now().minusSeconds(NEO4J_COMPENSATION_LEASE_SECONDS));
        if (reclaimed > 0) {
            LOGGER.warn("Neo4j compensation: reclaimed {} stale processing records", reclaimed);
        }
        List<ReplicaCompensationEntity> pending =
            compensationRepository.findPendingByType("neo4j", RECONCILE_BATCH_SIZE);
        if (pending.isEmpty()) {
            return;
        }
        LOGGER.info("Neo4j compensation reconcile: found {} pending records", pending.size());
        for (ReplicaCompensationEntity record : pending) {
            Long itemId = record.getItemId();
            if (itemId == null) {
                compensationRepository.markFailed(record.getId(), "item_id is null");
                continue;
            }
            // 解析失败必须与「明确为空、需文档级删除」区分：解析失败直接标记失败待人工处理，
            // 避免把单分块补偿误升级为整份文档的图删除。
            List<String> chunkIds = parseChunkIds(record.getChunkIds());
            if (chunkIds == null) {
                compensationRepository.markFailed(record.getId(), "chunk_ids JSON 解析失败，需人工处理");
                LOGGER.error("Neo4j compensation chunk_ids parse failed, marked failed: id={}", record.getId());
                continue;
            }
            // 乐观抢占，防止多实例并发重复处理
            int marked = compensationRepository.markProcessing(record.getId());
            if (marked == 0) {
                continue;
            }
            try {
                replayGraphDeletion(itemId, chunkIds);
                compensationRepository.markResolved(record.getId());
                LOGGER.info("Neo4j compensation resolved: id={}, itemId={}", record.getId(), itemId);
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "unknown error" : e.getMessage();
                if (reason.length() > 500) {
                    reason = reason.substring(0, 500);
                }
                int maxRetry = record.getMaxRetryCount() != null ? record.getMaxRetryCount().intValue() : 3;
                int retryCount = record.getRetryCount() != null ? record.getRetryCount().intValue() : 0;
                if (retryCount + 1 < maxRetry) {
                    LocalDateTime nextRetry = LocalDateTime.now().plusSeconds(NEO4J_COMPENSATION_RETRY_DELAY_SECONDS);
                    compensationRepository.markRetryable(record.getId(), reason, nextRetry);
                    LOGGER.warn(
                        "Neo4j compensation retryable: id={}, itemId={}, retry={}/{}",
                        record.getId(), itemId, retryCount + 1, maxRetry, e);
                } else {
                    compensationRepository.markFailed(record.getId(), reason);
                    LOGGER.warn("Neo4j compensation failed: id={}, itemId={}", record.getId(), itemId, e);
                }
            }
        }
    }

    /**
     * 按补偿记录的精确范围重放 Neo4j 图删除。
     *
     * <p>chunk_ids 为空或全部为 {@code item:*} 占位时走文档级删除；
     * 否则走单分块精确删除，避免按 item_id 过度删除同文档其他分块。</p>
     */
    private void replayGraphDeletion(Long itemId, List<String> chunkIds) {
        boolean documentLevel = chunkIds.isEmpty()
            || chunkIds.stream().allMatch(id -> id.startsWith("item:"));
        if (documentLevel) {
            pythonGateway.deleteGraphByItem(itemId);
        } else {
            pythonGateway.deleteGraphByChunkIds(chunkIds);
        }
    }

    private List<String> parseChunkIds(String chunkIdsJson) {
        if (chunkIdsJson == null || chunkIdsJson.isBlank()) {
            return List.of();
        }
        try {
            List<String> ids = objectMapper.readValue(chunkIdsJson, new TypeReference<List<String>>() {});
            return ids == null ? List.of() : ids;
        } catch (Exception e) {
            LOGGER.warn("Neo4j compensation chunk_ids parse failed: {}", chunkIdsJson, e);
            // 返回 null 以区分「解析失败」与「明确为空」；调用方据此标记失败而非文档级删除
            return null;
        }
    }

    /**
     * 外部数据源删除补偿（§6.6）：扫描所有已删除/停用的外部数据源，
     * 将其遗留的 knowledge items 软删除。
     *
     * <p>每 600 秒（10 分钟）执行一次。</p>
     *
     * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §6.6</p>
     *
     * <p>注意：活跃数据源的增量删除补偿由 API 驱动的
     * {@code POST /{sourceId}/reconcile} 端点处理（同步后立即执行），
     * 本定时任务仅处理数据源本身被删除/停用后的清理。</p>
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 300_000)
    public void compensateExternalDeletions() {
        if (!reconcileEnabled) {
            return;
        }

        // 1. 找到所有外部数据源（包括已删除的）
        List<DataSourceEntity> allSources = dataSourceRepository.findByKbId(null);
        if (allSources.isEmpty()) {
            return;
        }

        // 2. 分离：活跃的 vs 已删除/停用的
        List<DataSourceEntity> inactiveSources = new ArrayList<>();
        for (DataSourceEntity ds : allSources) {
            if (ds.getSourceType() == null) {
                continue;
            }
            String code = ds.getSourceType();
            if ("upload".equals(code) || "manual_input".equals(code)) {
                continue;
            }
            if ("deleted".equals(ds.getStatus()) || "disabled".equals(ds.getStatus())) {
                inactiveSources.add(ds);
            }
        }

        if (inactiveSources.isEmpty()) {
            return;
        }

        LOGGER.info("External deletion compensation: found {} inactive external data sources",
            inactiveSources.size());

        for (DataSourceEntity ds : inactiveSources) {
            try {
                compensateOneDataSource(ds);
            } catch (Exception e) {
                LOGGER.warn("External deletion compensation failed for dataSourceId={}, sourceType={}",
                    ds.getId(), ds.getSourceType() != null ? ds.getSourceType() : "null", e);
            }
        }
    }

    /**
     * 对单个已删除/停用的外部数据源执行清理：软删除其所有遗留 items。
     */
    private void compensateOneDataSource(DataSourceEntity ds) {
        List<KnowledgeItemEntity> dbItems = itemRepository.findByKbIdAndSourceType(
            ds.getKbId(), ds.getSourceType());

        if (dbItems.isEmpty()) {
            LOGGER.debug("External deletion compensation: dataSourceId={}, no orphan items", ds.getId());
            return;
        }

        int deletedCount = 0;
        for (KnowledgeItemEntity item : dbItems) {
            LOGGER.info("External deletion compensation: soft-deleting orphan itemId={}, title={}, sourceRef={}",
                item.getId(), item.getTitle(), item.getSourceRef());
            itemRepository.softDelete(item.getId());
            deletedCount++;
        }

        LOGGER.warn("External deletion compensation: dataSourceId={} is {}/{}, cleaned up {} orphan items",
            ds.getId(), ds.getStatus(), ds.getSourceType() != null ? ds.getSourceType() : "null",
            deletedCount);
    }

    /**
     * 重新通知 Python 执行一个卡住的 pending 任务。
     *
     * <p>这里刻意不做 {@code markTaskProcessing} 抢占：任务认领的唯一入口是 Python
     * 消费端的「Redis 分布式锁 + {@code UPDATE ... WHERE task_status='pending'} 条件认领」。
     * 若 Java 先把状态改成 processing，Python 的 {@code /tasks/notify} 会因
     * "already processing" 直接跳过，consume 的条件认领也因状态非 pending 而拒绝，
     * 任务会永久卡在 processing（历史 bug）。重复 notify 是安全的：Python 侧锁与
     * 条件认领保证只有一个 Worker 真正执行，其余返回 skipped。</p>
     */
    private void compensateOnePending(TaskEntity task) {
        if (task.getItemId() == null) {
            LOGGER.warn("Task missing item_id, taskCode={}", task.getTaskCode());
            return;
        }
        try {
            pythonGateway.notifyTask(task.getTaskCode());
            LOGGER.info("Compensation re-notify triggered for pending task taskCode={}", task.getTaskCode());
        } catch (Exception e) {
            LOGGER.error("Compensation trigger failed for taskCode={}", task.getTaskCode(), e);
        }
    }

    /**
     * 保留期与自动归档（能力 3）：每日低峰执行一次。
     *
     * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 3「调度」。
     * 方案写的是「每日低峰」，这里用 cron 固定在 03:30——避开业务高峰，
     * 也不与其它固定间隔任务（每 30/60/120/180/300 秒）撞在同一时刻。</p>
     *
     * <p><b>为什么不用 fixedDelay</b>：fixedDelay 的首次执行时刻取决于启动时间，
     * 滚动发布后多实例会在随机时刻同时跑。cron 固定时刻可预期；并发安全性由
     * {@code updateLifecycleState} 的条件更新（带 {@code fromState} 校验）保证——
     * 两个实例只有先到的那次能更新成功，后者看到状态已变会自动跳过。</p>
     *
     * <p>开关关闭时 {@link RetentionService#runOnce()} 直接返回，不查库。</p>
     */
    @Scheduled(cron = "${rag.retention.cron:0 30 3 * * ?}")
    public void applyRetentionPolicy() {
        try {
            RetentionRunResult result = retentionService.runOnce();
            if (result.hasAction()) {
                LOGGER.info("Retention policy applied: {}", result);
            }
        } catch (Exception e) {
            // 保留期任务失败不能影响其它补偿任务，必须自己兜住
            LOGGER.warn("Retention policy execution failed, will retry next schedule", e);
        }
    }
}
