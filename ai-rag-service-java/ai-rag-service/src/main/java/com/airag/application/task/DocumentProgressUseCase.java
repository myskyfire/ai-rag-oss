package com.airag.application.task;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.task.vo.DocumentProgressVO;
import com.airag.domain.task.vo.TaskStageVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.entity.TaskStageEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import com.airag.infrastructure.repository.TeamRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 文档入库进度的用户侧查询用例。
 *
 * <p>只返回当前用户有权访问的文档进度。归属判定：admin 放开；否则必须是
 * 文档创建人/所有者，或属于文档所在团队的在册成员。避免暴露全局任务中心。</p>
 */
@Component
public class DocumentProgressUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentProgressUseCase.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 阶段超过该时长无推进视为疑似卡住，与 WeKnora 的 20 分钟口径一致 */
    private static final long STALL_THRESHOLD_MINUTES = 20;

    private final TaskRepository taskRepository;
    private final TaskStageRepository taskStageRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final TeamRepository teamRepository;
    private final CurrentIdentityProvider identityProvider;

    public DocumentProgressUseCase(TaskRepository taskRepository,
                                   TaskStageRepository taskStageRepository,
                                   KnowledgeItemRepository knowledgeItemRepository,
                                   TeamRepository teamRepository,
                                   CurrentIdentityProvider identityProvider) {
        this.taskRepository = taskRepository;
        this.taskStageRepository = taskStageRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.teamRepository = teamRepository;
        this.identityProvider = identityProvider;
    }

    /**
     * 查询某个文档的处理进度（含阶段时间线）。
     */
    public DocumentProgressVO getByItem(Long itemId) {
        return getByItem(itemId, null);
    }

    /**
     * 查询某个文档的处理进度，并叠加知识库白名单收窄。
     *
     * <p>供受限凭证（如 API Key）调用：{@code allowedKbIds} 为 null 时不收窄；
     * 非 null（含空集）时仅允许白名单内的知识库，空集表示全部拒绝。
     * 归属判定与字段裁剪口径与 {@link #getByItem(Long)} 一致。</p>
     */
    public DocumentProgressVO getByItem(Long itemId, Set<Long> allowedKbIds) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "文档不存在");
        }
        requireAccess(item, allowedKbIds);
        return build(item, resolveTaskId(item));
    }

    /**
     * 解析文档的最新任务 ID。
     * 优先用 kb_item.latest_task_id；历史数据或上传回填缺失时，按 itemId 回退取最新任务。
     */
    private Long resolveTaskId(KnowledgeItemEntity item) {
        if (item.getLatestTaskId() != null) {
            return item.getLatestTaskId();
        }
        List<TaskEntity> tasks = taskRepository.findByItemId(item.getId());
        if (tasks == null || tasks.isEmpty()) {
            return null;
        }
        TaskEntity latest = tasks.get(0);
        for (TaskEntity task : tasks) {
            if (task.getId() != null && latest.getId() != null && task.getId() > latest.getId()) {
                latest = task;
            }
        }
        return latest.getId();
    }

    /**
     * 批量查询多个文档的进度，供上传面板一次拉取。
     */
    public List<DocumentProgressVO> listByItems(List<Long> itemIds) {
        List<DocumentProgressVO> result = new ArrayList<>();
        if (itemIds == null) {
            return result;
        }
        for (Long itemId : itemIds) {
            if (itemId == null) {
                continue;
            }
            KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
            if (item == null || !canAccess(item)) {
                continue;
            }
            result.add(build(item, resolveTaskId(item)));
        }
        return result;
    }

    private DocumentProgressVO build(KnowledgeItemEntity item, Long taskId) {
        DocumentProgressVO vo = new DocumentProgressVO();
        vo.setItemId(item.getId());
        vo.setTitle(item.getTitle());
        vo.setDocKey(item.getSourceRef());
        if (taskId == null) {
            taskId = resolveTaskId(item);
        }
        if (item.getCreatedAt() != null) {
            vo.setCreatedAt(item.getCreatedAt().format(DT_FMT));
        }
        if (item.getUpdateTime() != null) {
            vo.setUpdatedAt(item.getUpdateTime().format(DT_FMT));
        }
        if (taskId == null) {
            vo.setTaskStatus("pending");
            vo.setProgress(0);
            vo.setStalled(false);
            vo.setStages(new ArrayList<>());
            return vo;
        }
        TaskEntity task = taskRepository.findById(taskId);
        if (task == null) {
            vo.setTaskStatus("pending");
            vo.setProgress(0);
            vo.setStalled(false);
            vo.setStages(new ArrayList<>());
            return vo;
        }
        vo.setTaskCode(task.getTaskCode());
        vo.setTaskStatus(task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null);

        List<TaskStageEntity> stageEntities = taskStageRepository.listByTaskCode(task.getTaskCode());
        List<TaskStageVO> stages = new ArrayList<>();
        Integer realProgress = null;
        LocalDateTime lastActivity = task.getUpdatedAt();
        for (TaskStageEntity stage : stageEntities) {
            TaskStageVO stageVo = new TaskStageVO();
            stageVo.setStage(stage.getStage());
            stageVo.setStageLabel(TaskStageRepository.label(stage.getStage()));
            stageVo.setStageOrder(stage.getStageOrder());
            stageVo.setStageStatus(stage.getStageStatus());
            stageVo.setProgress(stage.getProgress());
            stageVo.setOverallProgress(stage.getOverallProgress());
            stageVo.setMetrics(taskStageRepository.metricsAsMap(stage));
            stageVo.setErrorCode(stage.getErrorCode());
            stageVo.setErrorMessage(stage.getErrorMessage());
            if (stage.getStartedAt() != null) {
                stageVo.setStartedAt(stage.getStartedAt().format(DT_FMT));
            }
            if (stage.getFinishedAt() != null) {
                stageVo.setFinishedAt(stage.getFinishedAt().format(DT_FMT));
                if (stage.getFinishedAt().isAfter(lastActivity)) {
                    lastActivity = stage.getFinishedAt();
                }
            }
            stageVo.setDurationMs(stage.getDurationMs());
            stages.add(stageVo);
            if (stage.getOverallProgress() != null) {
                realProgress = realProgress == null ? stage.getOverallProgress() : Math.max(realProgress, stage.getOverallProgress());
            }
        }
        vo.setStages(stages);

        TaskStageEntity running = null;
        for (TaskStageEntity stage : stageEntities) {
            if ("running".equals(stage.getStageStatus())) {
                running = stage;
                break;
            }
        }
        if (running != null) {
            vo.setCurrentStage(running.getStage());
            vo.setCurrentStageLabel(TaskStageRepository.label(running.getStage()));
        }
        // 进度优先用真实阶段上报；无阶段数据时回退到任务状态硬编码
        int fallback = "success".equals(vo.getTaskStatus()) ? 100
                : ("processing".equals(vo.getTaskStatus()) ? 50 : 0);
        vo.setProgress(realProgress != null ? realProgress : fallback);

        TaskStageEntity failed = null;
        for (TaskStageEntity stage : stageEntities) {
            if ("failed".equals(stage.getStageStatus())) {
                failed = stage;
                break;
            }
        }
        if (failed != null) {
            vo.setErrorCode(failed.getErrorCode());
            vo.setErrorMessage(failed.getErrorMessage());
        }

        boolean stalled = false;
        if ("processing".equals(vo.getTaskStatus()) && lastActivity != null) {
            stalled = Duration.between(lastActivity, LocalDateTime.now()).toMinutes() >= STALL_THRESHOLD_MINUTES;
        }
        vo.setStalled(stalled);
        return vo;
    }

    private void requireAccess(KnowledgeItemEntity item, Set<Long> allowedKbIds) {
        if (allowedKbIds != null
                && (item.getKbId() == null || !allowedKbIds.contains(item.getKbId()))) {
            throw new BizException(ErrorCodes.FORBIDDEN, "当前凭证无权访问该知识库");
        }
        if (!canAccess(item)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权查看该文档的进度");
        }
    }

    private boolean canAccess(KnowledgeItemEntity item) {
        if (identityProvider.isAdmin()) {
            return true;
        }
        Long userId = identityProvider.getCurrentUserId();
        if (userId == null) {
            return false;
        }
        if (userId.equals(item.getCreatedBy()) || userId.equals(item.getOwnerId())) {
            return true;
        }
        return item.getTeamId() != null && teamRepository.isActiveMember(item.getTeamId(), userId);
    }
}
