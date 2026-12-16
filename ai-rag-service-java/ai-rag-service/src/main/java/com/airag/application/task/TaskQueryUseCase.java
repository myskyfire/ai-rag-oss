package com.airag.application.task;

import com.airag.common.response.PageVO;
import com.airag.domain.task.service.TaskDomainService;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 任务查询用例。
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Component
public class TaskQueryUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskQueryUseCase.class);

    private final TaskDomainService taskDomainService;

    public TaskQueryUseCase(TaskDomainService taskDomainService) {
        this.taskDomainService = taskDomainService;
    }

    /**
     * 多条件筛选查询任务列表（G-7）。
     *
     * @param itemId         知识对象 ID（可选）
     * @param taskStatus     任务状态（可选）
     * @param taskType       任务类型（可选）
     * @param sourceType     来源类型（可选）
     * @param createdAtStart 创建时间起始（可选）
     * @param createdAtEnd   创建时间截止（可选）
     * @return 任务摘要列表
     */
    public List<TaskSummaryVO> list(Long itemId, String taskStatus,
                                    String taskType, String sourceType,
                                    String createdAtStart, String createdAtEnd) {
        LOGGER.info("【RAG任务】查询任务列表 | itemId={} | taskStatus={} | taskType={} | sourceType={}", itemId, taskStatus, taskType, sourceType);
        return taskDomainService.listByFilter(itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd);
    }

    /**
     * 多条件分页查询（DB 级分页）。
     */
    public PageVO<TaskSummaryVO> listPage(Long itemId, String taskStatus,
                                          String taskType, String sourceType,
                                          String createdAtStart, String createdAtEnd,
                                          int pageNo, int pageSize) {
        LOGGER.info("【RAG任务】分页查询任务 | itemId={} | taskStatus={} | pageNo={} | pageSize={}", itemId, taskStatus, pageNo, pageSize);
        return taskDomainService.listPage(itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd, pageNo, pageSize);
    }

    /** 兼容旧调用 */
    public List<TaskSummaryVO> list(Long itemId, String taskStatus) {
        LOGGER.info("【RAG任务】查询任务列表(兼容) | itemId={} | taskStatus={}", itemId, taskStatus);
        return taskDomainService.listByFilter(itemId, taskStatus);
    }

    public TaskDetailVO get(String taskCode) {
        LOGGER.info("【RAG任务】查询任务详情 | taskCode={}", taskCode);
        return taskDomainService.getByCode(taskCode);
    }

    public List<TaskDetailVO> listDetails(Long itemId) {
        LOGGER.info("【RAG任务】查询任务详情列表 | itemId={}", itemId);
        return taskDomainService.listDetails(itemId);
    }

    public void cancel(String taskCode) {
        LOGGER.info("【RAG任务】取消任务 | taskCode={}", taskCode);
        taskDomainService.cancel(taskCode);
    }

    public void ignore(String taskCode) {
        LOGGER.info("【RAG任务】忽略失败任务 | taskCode={}", taskCode);
        taskDomainService.ignore(taskCode);
    }

    public Map<String, Object> summary() {
        LOGGER.info("【RAG任务】查询任务状态统计");
        return taskDomainService.summary();
    }
}
