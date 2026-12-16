package com.airag.infrastructure.scheduler;

import com.airag.application.webhook.WebhookEvent;
import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.infrastructure.entity.TaskDeadLetterEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.TaskDeadLetterRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 任务死信清扫器：把重试耗尽 / 永久失败的 failed 任务落入 kb_task_dead_letter。
 *
 * <p>设计依据：{@code ai-rag-doc/元数据体系与失败处理改造方案.md} §3。
 * 写死信幂等（task_code 唯一），重复扫描不会重复记录。不改动 kb_task 原状态，
 * 也不影响现有 {@link TaskCompensationScheduler#retryFailedTasks()} 的重试逻辑。</p>
 */
@Component
public class TaskDeadLetterScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskDeadLetterScheduler.class);

    /** 永久失败错误码：与 Python RetryPolicy._PERMANENT_ERROR_CODES 保持一致。 */
    private static final Set<String> PERMANENT_ERROR_CODES = Set.of(
            "SOURCE_CONTENT_MISSING", "QUOTA_EXHAUSTED", "CONTENT_VIOLATION",
            "UNPARSEABLE_FORMAT", "INVALID_CREDENTIALS");
    private static final int SWEEP_BATCH_SIZE = 50;

    private final TaskRepository taskRepository;
    private final TaskDeadLetterRepository deadLetterRepository;
    private final WebhookEventPublisher webhookEventPublisher;

    public TaskDeadLetterScheduler(TaskRepository taskRepository,
                                    TaskDeadLetterRepository deadLetterRepository,
                                    WebhookEventPublisher webhookEventPublisher) {
        this.taskRepository = taskRepository;
        this.deadLetterRepository = deadLetterRepository;
        this.webhookEventPublisher = webhookEventPublisher;
    }

    /** 每 5 分钟扫描最终失败任务并落死信。 */
    @Scheduled(fixedDelay = 300_000, initialDelay = 180_000)
    public void sweepDeadLetters() {
        var tasks = taskRepository.findFailedTasksNeedingDeadLetter(PERMANENT_ERROR_CODES, SWEEP_BATCH_SIZE);
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        int written = 0;
        for (TaskEntity task : tasks) {
            try {
                TaskDeadLetterEntity dl = new TaskDeadLetterEntity();
                dl.setTaskCode(task.getTaskCode());
                dl.setTaskType(task.getTaskType() != null ? task.getTaskType().getCode() : null);
                dl.setItemId(task.getItemId());
                dl.setFailureKind(PERMANENT_ERROR_CODES.contains(task.getErrorCode()) ? "permanent" : "exhausted");
                dl.setErrorCode(task.getErrorCode());
                dl.setLastError(task.getErrorMessage());
                dl.setFailCount(task.getRetryCount() != null ? task.getRetryCount() : 0);
                dl.setPayload(task.getPayload());
                if (deadLetterRepository.recordIfAbsent(dl)) {
                    written++;
                    publishDeadLetterEvent(task, dl);
                }
            } catch (Exception e) {
                LOGGER.warn("【死信】写入失败 | taskCode={} | msg={}", task.getTaskCode(), e.getMessage());
            }
        }
        if (written > 0) {
            LOGGER.info("【死信】本轮写入 {} 条死信记录（扫描 {} 条失败任务）", written, tasks.size());
        }
    }

    /** 死信出站 Webhook；只在首次成功落死信时发，fail-open 不影响清扫。 */
    private void publishDeadLetterEvent(TaskEntity task, TaskDeadLetterEntity dl) {
        try {
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("taskCode", task.getTaskCode());
            payload.put("taskType", dl.getTaskType());
            payload.put("itemId", dl.getItemId());
            payload.put("failureKind", dl.getFailureKind());
            payload.put("errorCode", dl.getErrorCode());
            webhookEventPublisher.publishWithTrace(WebhookEvent.TASK_DEAD_LETTER, payload);
        } catch (Exception e) {
            LOGGER.warn("【Webhook】死信事件发布失败（已降级）| taskCode={} | msg={}",
                    task.getTaskCode(), e.getMessage());
        }
    }
}
