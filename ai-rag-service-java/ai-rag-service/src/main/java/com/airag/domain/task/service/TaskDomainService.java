package com.airag.domain.task.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.TaskRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 异步任务查询领域服务。Repository 返回 Entity，DomainService 做映射。
 */
@Service
public class TaskDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskDomainService.class);

    private static final long STALL_THRESHOLD_MINUTES = 20;

    private final TaskRepository taskRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final TaskStageRepository taskStageRepository;

    public TaskDomainService(TaskRepository taskRepository,
                            KnowledgeItemRepository knowledgeItemRepository,
                            SourceSyncRunRepository sourceSyncRunRepository,
                            TaskStageRepository taskStageRepository) {
        this.taskRepository = taskRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.taskStageRepository = taskStageRepository;
    }

    public TaskDetailVO getTaskDetail(Long taskId) {
        TaskEntity entity = taskRepository.findById(taskId);
        if (entity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Task not found");
        }
        return TaskConverter.toDetail(entity);
    }

    public TaskDetailVO getByCode(String taskCode) {
        LOGGER.info("【RAG任务】查询任务详情 | taskCode={}", taskCode);
        TaskEntity entity = taskRepository.findByCode(taskCode);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Task not found: " + taskCode);
        }
        return TaskConverter.toDetail(entity, taskStageRepository.currentOverallProgress(taskCode));
    }

    public List<TaskDetailVO> listDetails(Long itemId) {
        LOGGER.info("【RAG任务】查询任务详情列表 | itemId={}", itemId);
        List<TaskEntity> entities = taskRepository.findByItemId(itemId);
        List<TaskDetailVO> result = new ArrayList<>(entities.size());
        for (TaskEntity e : entities) {
            result.add(TaskConverter.toDetail(e));
        }
        return result;
    }

    public List<TaskSummaryVO> listSummaries() {
        return toSummaryList(taskRepository.findLatest());
    }

    public List<TaskSummaryVO> listByFilter(Long itemId, String taskStatus) {
        Page<TaskEntity> page = taskRepository.selectPageByFilter(itemId, taskStatus, null, null, null, null, 1, 200);
        return toSummaryList(page.getRecords());
    }

    public List<TaskSummaryVO> listByFilter(Long itemId, String taskStatus,
                                            String taskType, String sourceType,
                                            String createdAtStart, String createdAtEnd) {
        LOGGER.info("【RAG任务】多条件筛选任务 | itemId={} | taskStatus={} | taskType={} | sourceType={}", itemId, taskStatus, taskType, sourceType);
        Page<TaskEntity> page = taskRepository.selectPageByFilter(itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd, 1, 200);
        return toSummaryList(page.getRecords());
    }

    /**
     * 多条件分页查询（MyBatis-Plus Page）。
     */
    public PageVO<TaskSummaryVO> listPage(Long itemId, String taskStatus,
                                          String taskType, String sourceType,
                                          String createdAtStart, String createdAtEnd,
                                          int pageNo, int pageSize) {
        Page<TaskEntity> page = taskRepository.selectPageByFilter(itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd, pageNo, pageSize);
        return PageVO.of(pageNo, pageSize, page.getTotal(), toSummaryList(page.getRecords()));
    }

    @Transactional
    public void cancel(String taskCode) {
        LOGGER.info("【RAG任务】取消任务 | taskCode={}", taskCode);
        TaskEntity task = taskRepository.findByCode(taskCode);
        if (task == null || taskRepository.cancelTask(taskCode) == 0) {
            return;
        }
        if (task.getTaskType() == TaskType.SYNC) {
            sourceSyncRunRepository.fail(taskCode, "sync_cancelled", "同步任务已取消", null,
                    java.time.LocalDateTime.now());
        }
    }

    /**
     * 任务状态聚合统计。
     *
     * @return 各状态计数，total 为全部任务数
     */
    public Map<String, Object> summary() {
        Map<TaskStatus, Long> counts = taskRepository.countByStatus();
        Map<String, Object> result = new HashMap<>();
        long total = 0L;
        for (Map.Entry<TaskStatus, Long> entry : counts.entrySet()) {
            result.put(entry.getKey().getCode(), entry.getValue());
            total += entry.getValue();
        }
        // 补齐未出现的状态为 0，保证前端展示稳定
        for (TaskStatus status : TaskStatus.values()) {
            result.putIfAbsent(status.getCode(), 0L);
        }
        result.put("total", total);
        // 按阶段积压数（当前 running 的各阶段任务数），回答"卡在解析还是富化"
        Map<String, Long> backlog = taskStageRepository.countBacklogByStage();
        Map<String, Object> stageBacklog = new HashMap<>();
        for (Map.Entry<String, Long> entry : backlog.entrySet()) {
            String key = "other".equals(entry.getKey()) ? "其他" : TaskStageRepository.label(entry.getKey());
            stageBacklog.put(key != null ? key : entry.getKey(), entry.getValue());
        }
        result.put("stageBacklog", stageBacklog);
        return result;
    }

    private List<TaskSummaryVO> toSummaryList(List<TaskEntity> entities) {
        // collect itemIds to batch lookup titles
        Map<Long, String> titleMap = new HashMap<>();
        for (TaskEntity e : entities) {
            if (e.getItemId() != null && !titleMap.containsKey(e.getItemId())) {
                titleMap.put(e.getItemId(), null);
            }
        }
        if (!titleMap.isEmpty()) {
            for (Map.Entry<Long, String> entry : titleMap.entrySet()) {
                try {
                    KnowledgeItemEntity item = knowledgeItemRepository.findById(entry.getKey());
                    if (item != null) {
                        titleMap.put(entry.getKey(), item.getTitle());
                    }
                } catch (Exception ignored) {
                    // ignore lookup failures
                }
            }
        }

        List<TaskSummaryVO> result = new ArrayList<>(entities.size());
        for (TaskEntity e : entities) {
            String code = e.getTaskCode();
            Integer realProgress = code != null ? taskStageRepository.currentOverallProgress(code) : null;
            String runningStage = code != null ? taskStageRepository.currentRunningStage(code) : null;
            boolean stalled = isStalled(e);
            TaskSummaryVO vo = TaskConverter.toSummary(e, realProgress, runningStage,
                    TaskStageRepository.label(runningStage), stalled);
            if (e.getItemId() != null && titleMap.containsKey(e.getItemId())) {
                vo.setItemTitle(titleMap.get(e.getItemId()));
            }
            result.add(vo);
        }
        return result;
    }

    /**
     * 卡住判定：processing 状态且超过阈值时间未更新（updated_at 由阶段上报/心跳推进）。
     * 展示层提示，不改变实际状态机。
     */
    private boolean isStalled(TaskEntity task) {
        if (task.getTaskStatus() != TaskStatus.PROCESSING) {
            return false;
        }
        LocalDateTime anchor = task.getUpdatedAt() != null ? task.getUpdatedAt() : task.getStartedAt();
        return anchor != null
                && Duration.between(anchor, LocalDateTime.now()).toMinutes() >= STALL_THRESHOLD_MINUTES;
    }

    /** 忽略失败任务（管理员专属，Controller 已校验）。 */
    public void ignore(String taskCode) {
        LOGGER.info("【RAG任务】忽略失败任务 | taskCode={}", taskCode);
        if (taskRepository.markIgnored(taskCode) == 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "仅失败任务可忽略");
        }
    }
}
