package com.airag.application.item;

import cn.hutool.json.JSONUtil;
import com.airag.application.structuredsource.core.StructuredSourcePublicationProgressService;
import com.airag.application.tag.AutoTagUseCase;
import com.airag.application.webhook.WebhookEvent;
import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 知识对象任务回调与重试用例。
 *
 * @author Copilot
 * @since 2026-06-23
 */
@Component
public class KnowledgeItemTaskCallbackUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeItemTaskCallbackUseCase.class);
    private static final Set<String> SOURCE_SYNC_PHASES = Set.of(
            "starting", "fetch", "normalize", "persist", "enqueue_followups", "completed", "failed");
    /** 允许派生 chunk 问题生成的主索引类任务（旁路任务自身回调不触发，避免循环派生）。 */
    private static final Set<String> INDEX_TASK_TYPES = Set.of("index", "parse", "chunk", "reindex");

    private final KnowledgeItemDomainService knowledgeItemDomainService;
    private final StructuredSourcePublicationProgressService publicationProgressService;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final DocumentSummaryUseCase documentSummaryUseCase;
    private final AutoTagUseCase autoTagUseCase;
    private final FaqQuestionUseCase faqQuestionUseCase;
    private final WebhookEventPublisher webhookEventPublisher;

    public KnowledgeItemTaskCallbackUseCase(KnowledgeItemDomainService knowledgeItemDomainService,
                                            StructuredSourcePublicationProgressService publicationProgressService,
                                            SourceSyncRunRepository sourceSyncRunRepository,
                                            DocumentSummaryUseCase documentSummaryUseCase,
                                            AutoTagUseCase autoTagUseCase,
                                            FaqQuestionUseCase faqQuestionUseCase,
                                            WebhookEventPublisher webhookEventPublisher) {
        this.knowledgeItemDomainService = knowledgeItemDomainService;
        this.publicationProgressService = publicationProgressService;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.documentSummaryUseCase = documentSummaryUseCase;
        this.autoTagUseCase = autoTagUseCase;
        this.faqQuestionUseCase = faqQuestionUseCase;
        this.webhookEventPublisher = webhookEventPublisher;
    }

    /**
     * 接收 Python 任务回调，并在领域任务状态落库后汇总结构化发布进度。
     *
     * <p>发布状态只能基于权威任务回调结果派生，避免回调被拒绝或未持久化时提前触发图恢复。</p>
     *
     * @param command Python 回调命令
     * @return 已持久化的任务详情
     */
    public TaskDetailVO accept(TaskCallbackCommand command) {
        LOGGER.info("【RAG任务】接收回调 | taskCode={} | taskStatus={}", command.getTaskCode(), command.getTaskStatus());
        TaskDetailVO result = knowledgeItemDomainService.acceptTaskCallback(command);
        publicationProgressService.recordTaskOutcome(result.getTaskCode(), result.getTaskStatus());
        recordSourceSyncRunOutcome(result, command.getDetail());
        deriveSummary(result);
        deriveAutoTag(result);
        deriveFaqQuestions(result);
        publishTaskOutcome(result, command.getDetail());
        LOGGER.info("【RAG任务】回调处理完成 | taskCode={} | taskStatus={}", result.getTaskCode(), result.getTaskStatus());
        return result;
    }

    /**
     * 任务终态出站 Webhook（L3 事件订阅）：success -> item.ingested，failed/cancelled -> item.failed。
     * 只对终态发、processing 中间态不发，避免刷屏。发布器内部 fail-open，不影响主流程。
     */
    private void publishTaskOutcome(TaskDetailVO task, Map<String, Object> detail) {
        String status = task.getTaskStatus();
        String eventType;
        if ("success".equals(status)) {
            eventType = WebhookEvent.ITEM_INGESTED;
        } else if ("failed".equals(status) || "cancelled".equals(status)) {
            eventType = WebhookEvent.ITEM_FAILED;
        } else {
            return;
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("taskCode", task.getTaskCode());
        payload.put("taskType", task.getTaskType());
        payload.put("status", status);
        payload.put("itemId", task.getItemId());
        if (!"success".equals(status)) {
            payload.put("errorCode", stringValue(detail, "errorCode", null));
        }
        webhookEventPublisher.publishWithTrace(eventType, payload);
    }

    /**
     * 索引成功后旁路派生 chunk 问题生成任务（默认关，由 KB ext_attrs.enableFaqGeneration 控制）。
     * 仅主索引类任务回调触发；旁路任务（summary/chunk_question/auto_tag）自身回调不得再次派生，避免循环。
     */
    private void deriveFaqQuestions(TaskDetailVO task) {
        if (task.getItemId() == null || !"success".equals(task.getTaskStatus())) {
            return;
        }
        String taskType = task.getTaskType();
        if (taskType == null || !INDEX_TASK_TYPES.contains(taskType)) {
            return;
        }
        try {
            faqQuestionUseCase.deriveForIndexedItem(task.getItemId());
        } catch (Exception e) {
            LOGGER.warn("【问题生成】派生失败（不阻断主流程）| itemId={}", task.getItemId(), e);
        }
    }

    /**
     * 索引成功后派生结构化摘要任务（旁路，失败不影响 indexed 状态）。
     */
    private void deriveSummary(TaskDetailVO task) {
        if (task.getItemId() == null || !"success".equals(task.getTaskStatus())) {
            return;
        }
        try {
            documentSummaryUseCase.ensureForIndexedItem(task.getItemId());
        } catch (Exception e) {
            LOGGER.warn("【摘要】派生摘要记录失败（不阻断主流程）| itemId={}", task.getItemId(), e);
        }
    }

    /** 索引成功后旁路自动打标（默认关，由 KB ext_attrs.autoTagEnabled 控制）。 */
    private void deriveAutoTag(TaskDetailVO task) {
        if (task.getItemId() == null || !"success".equals(task.getTaskStatus())) {
            return;
        }
        try {
            autoTagUseCase.autoTag(task.getItemId());
        } catch (Exception e) {
            LOGGER.warn("【自动打标】派生失败（不阻断主流程）| itemId={}", task.getItemId(), e);
        }
    }

    private void recordSourceSyncRunOutcome(TaskDetailVO task, Map<String, Object> detail) {
        LocalDateTime now = LocalDateTime.now();
        String status = task.getTaskStatus();
        if ("processing".equals(status)) {
            sourceSyncRunRepository.recordProgress(task.getTaskCode(), sourceSyncPhase(detail, "starting"),
                    boundedPercent(integerValue(detail == null ? null : detail.get("progressPercent"))),
                    nonNegative(integerValue(detail == null ? null : detail.get("totalItems"))), now);
        } else if ("success".equals(status)) {
            sourceSyncRunRepository.complete(task.getTaskCode(), successSummary(detail), now);
        } else if ("failed".equals(status) || "cancelled".equals(status)) {
            String errorCode = stringValue(detail, "errorCode", "sync_failed");
            String errorSummary = stringValue(detail, "errorSummary", "同步任务返回受控失败结果");
            sourceSyncRunRepository.fail(task.getTaskCode(), errorCode, truncate(errorSummary, 512),
                    sanitizedResultSummary(detail), now);
        }
    }

    private SourceSyncRunEntity successSummary(Map<String, Object> detail) {
        SourceSyncRunEntity summary = new SourceSyncRunEntity();
        boolean aclRefresh = isAclRefresh(detail);
        if (aclRefresh) {
            // ACL 周期重拉复用 SourceSyncRun 既有进度字段：
            // updatedCount=ACL 快照被刷新数，syncedCount=刷新成功处理数(refreshed+unchanged)，
            // created/deleted/followup 恒为 0；普通同步（operation 缺省）口径保持不变。
            int refreshed = nonNegative(integerValue(value(detail, "refreshedCount")));
            int unchanged = nonNegative(integerValue(value(detail, "unchangedCount")));
            summary.setTotalItems(nonNegative(integerValue(value(detail, "totalItems"))));
            summary.setSyncedCount(refreshed + unchanged);
            summary.setCreatedCount(0);
            summary.setUpdatedCount(refreshed);
            summary.setUnchangedCount(unchanged);
            summary.setDeletedCount(0);
            summary.setFailedCount(nonNegative(integerValue(value(detail, "failedCount"))));
            summary.setFollowupTaskCount(0);
        } else {
            summary.setTotalItems(nonNegative(integerValue(value(detail, "totalItems"))));
            summary.setSyncedCount(nonNegative(integerValue(value(detail, "syncedCount"))));
            summary.setCreatedCount(nonNegative(integerValue(value(detail, "createdCount"))));
            summary.setUpdatedCount(nonNegative(integerValue(value(detail, "updatedCount"))));
            summary.setUnchangedCount(nonNegative(integerValue(value(detail, "unchangedCount"))));
            summary.setDeletedCount(nonNegative(integerValue(value(detail, "deletedCount"))));
            summary.setFailedCount(nonNegative(integerValue(value(detail, "failedCount"))));
            summary.setFollowupTaskCount(collectionSize(value(detail, "followupTasks")));
        }
        summary.setResultSummaryJson(sanitizedResultSummary(detail));
        return summary;
    }

    private boolean isAclRefresh(Map<String, Object> detail) {
        return detail != null
                && ("acl_refresh".equals(stringValue(detail, "operation", null))
                || detail.containsKey("refreshedCount"));
    }

    private Object value(Map<String, Object> detail, String key) {
        return detail == null ? null : detail.get(key);
    }

    private String stringValue(Map<String, Object> detail, String key, String defaultValue) {
        Object value = value(detail, key);
        if (!(value instanceof String) || ((String) value).isBlank()) {
            return defaultValue;
        }
        return (String) value;
    }

    private String sourceSyncPhase(Map<String, Object> detail, String defaultValue) {
        String phase = stringValue(detail, "phase", defaultValue);
        return phase != null && SOURCE_SYNC_PHASES.contains(phase) ? phase : defaultValue;
    }

    private int boundedPercent(int value) {
        return Math.max(0, Math.min(value, 100));
    }

    private int nonNegative(int value) {
        return Math.max(value, 0);
    }

    private String sanitizedResultSummary(Map<String, Object> detail) {
        if (detail == null || detail.isEmpty()) {
            return null;
        }
        boolean aclRefresh = isAclRefresh(detail);
        int totalItems = nonNegative(integerValue(value(detail, "totalItems")));
        int refreshedCount = aclRefresh ? nonNegative(integerValue(value(detail, "refreshedCount"))) : 0;
        int createdCount = aclRefresh ? 0 : nonNegative(integerValue(value(detail, "createdCount")));
        int updatedCount = aclRefresh
                ? refreshedCount : nonNegative(integerValue(value(detail, "updatedCount")));
        int unchangedCount = nonNegative(integerValue(value(detail, "unchangedCount")));
        int deletedCount = aclRefresh ? 0 : nonNegative(integerValue(value(detail, "deletedCount")));
        int failedCount = nonNegative(integerValue(value(detail, "failedCount")));
        int syncedCount = aclRefresh
                ? updatedCount + unchangedCount
                : nonNegative(integerValue(value(detail, "syncedCount")));
        int followupTaskCount = aclRefresh ? 0 : collectionSize(value(detail, "followupTasks"));

        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("schemaVersion", stringValue(detail, "schemaVersion", "v1"));
        if (aclRefresh) {
            summary.put("operation", "acl_refresh");
        }
        summary.put("phase", sourceSyncPhase(detail, null));
        summary.put("totalItems", totalItems);
        summary.put("syncedCount", syncedCount);
        summary.put("createdCount", createdCount);
        summary.put("updatedCount", updatedCount);
        summary.put("unchangedCount", unchangedCount);
        summary.put("deletedCount", deletedCount);
        summary.put("failedCount", failedCount);
        summary.put("followupTaskCount", followupTaskCount);
        if (aclRefresh) {
            summary.put("refreshedCount", refreshedCount);
        }
        String errorCode = stringValue(detail, "errorCode", null);
        if (errorCode != null) {
            summary.put("errorCode", errorCode);
        }
        return JSONUtil.toJsonStr(summary);
    }

    private String truncate(String value, int maxLength) {
        return value != null && value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private int integerValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private int collectionSize(Object value) {
        return value instanceof Collection<?> ? ((Collection<?>) value).size() : 0;
    }

    public TaskDetailVO retry(String taskCode) {
        LOGGER.info("【RAG任务】重试任务 | taskCode={}", taskCode);
        return knowledgeItemDomainService.retryTask(taskCode);
    }
}
