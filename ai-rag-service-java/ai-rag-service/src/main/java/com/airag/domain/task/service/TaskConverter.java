package com.airag.domain.task.service;

import com.airag.domain.item.vo.AsyncTaskRefVO;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.airag.infrastructure.entity.TaskEntity;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TaskEntity → VO 转换工具。Repository 返回 Entity，领域层负责映射。
 */
public final class TaskConverter {

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private TaskConverter() {
    }

    /**
     * Entity → TaskDetailVO。
     */
    public static TaskDetailVO toDetail(TaskEntity entity) {
        return toDetail(entity, null);
    }

    /**
     * Entity → TaskDetailVO，可注入真实进度（来自阶段时间线）。
     */
    public static TaskDetailVO toDetail(TaskEntity entity, Integer realProgress) {
        if (entity == null) {
            return null;
        }
        TaskDetailVO detail = new TaskDetailVO();
        detail.setTaskId(entity.getId());
        detail.setTaskCode(entity.getTaskCode());
        detail.setTaskType(entity.getTaskType() != null ? entity.getTaskType().getCode() : null);
        detail.setTaskStatus(entity.getTaskStatus() != null ? entity.getTaskStatus().getCode() : null);
        detail.setItemId(entity.getItemId());
        detail.setFileId(entity.getFileId());
        detail.setSourceType(entity.getSourceType() != null ? entity.getSourceType().getCode() : null);
        detail.setErrorCode(entity.getErrorCode());
        detail.setErrorMessage(cleanErrorMessage(entity.getErrorMessage()));
        detail.setRetryCount(entity.getRetryCount());
        detail.setMaxRetryCount(entity.getMaxRetryCount());
        detail.setStartedAt(fmt(entity.getStartedAt()));
        detail.setFinishedAt(fmt(entity.getFinishedAt()));
        detail.setNextRetryTime(fmt(entity.getNextRetryTime()));
        detail.setUpdatedAt(fmt(entity.getUpdatedAt()));
        detail.setProgress(resolveProgress(entity, realProgress));
        return detail;
    }

    /**
     * Entity → TaskSummaryVO。
     */
    public static TaskSummaryVO toSummary(TaskEntity entity) {
        return toSummary(entity, null, null, null, false);
    }

    /**
     * Entity → TaskSummaryVO，注入真实进度、当前阶段、卡住判定。
     */
    public static TaskSummaryVO toSummary(TaskEntity entity, Integer realProgress,
                                          String currentStage, String currentStageLabel, boolean stalled) {
        TaskSummaryVO vo = new TaskSummaryVO(entity.getId(),
            entity.getTaskType() != null ? entity.getTaskType().getCode() : null,
            entity.getTaskStatus() != null ? entity.getTaskStatus().getCode() : null);
        vo.setTaskCode(entity.getTaskCode());
        vo.setCreatedAt(fmt(entity.getCreatedAt()));
        vo.setUpdatedAt(fmt(entity.getUpdatedAt()));
        vo.setStartedAt(fmt(entity.getStartedAt()));
        vo.setFinishedAt(fmt(entity.getFinishedAt()));
        vo.setNextRetryTime(fmt(entity.getNextRetryTime()));
        vo.setErrorCode(entity.getErrorCode());
        vo.setErrorMessage(cleanErrorMessage(entity.getErrorMessage()));
        vo.setRetryCount(entity.getRetryCount());
        vo.setMaxRetryCount(entity.getMaxRetryCount());
        vo.setCurrentStage(currentStage);
        vo.setCurrentStageLabel(currentStageLabel);
        vo.setStalled(stalled);
        vo.setProgress(resolveProgress(entity, realProgress));
        return vo;
    }

    /** 进度按状态定基准：成功恒为100；进行中用阶段上报的真实值；其余回退。 */
    private static int resolveProgress(TaskEntity entity, Integer realProgress) {
        if (entity.getTaskStatus() == null) {
            return 0;
        }
        switch (entity.getTaskStatus()) {
            case SUCCESS:
                return 100;
            case PROCESSING:
                return realProgress != null
                        ? Math.max(0, Math.min(100, realProgress)) : 50;
            default:
                // failed/pending/cancelled/ignored：展示阶段已推进到的真实进度，无则 0
                return realProgress != null ? Math.max(0, Math.min(100, realProgress)) : 0;
        }
    }

    private static String fmt(java.time.LocalDateTime value) {
        return value != null ? value.format(DT_FMT) : null;
    }

    /**
     * 清洗失败原因：库里可能存的是整个 detail map 的 toString，
     * 形如 {@code {schemaVersion=v1, phase=failed, errorCode=xxx, errorSummary=真实原因}}，
     * 提取 errorSummary 展示；纯文本原样返回；过长截断。
     */
    private static final Pattern ERROR_SUMMARY = Pattern.compile("errorSummary=([^,}]+)");

    static String cleanErrorMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String result = raw;
        Matcher matcher = ERROR_SUMMARY.matcher(raw);
        if (matcher.find()) {
            String summary = matcher.group(1).trim();
            if (!summary.isEmpty()) {
                result = summary;
            }
        }
        return result.length() > 500 ? result.substring(0, 500) : result;
    }

    /**
     * TaskDetailVO → AsyncTaskRefVO。
     */
    public static AsyncTaskRefVO toTaskRef(TaskDetailVO detail) {
        AsyncTaskRefVO taskRef = new AsyncTaskRefVO();
        taskRef.setTaskId(detail.getTaskId());
        taskRef.setTaskCode(detail.getTaskCode());
        taskRef.setTaskType(detail.getTaskType());
        taskRef.setTaskStatus(detail.getTaskStatus());
        return taskRef;
    }
}
