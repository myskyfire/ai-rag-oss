package com.airag.controller;

import com.airag.application.item.KnowledgeItemTaskCallbackUseCase;
import com.airag.application.task.DocumentProgressUseCase;
import com.airag.application.task.TaskQueryUseCase;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.task.vo.DocumentProgressVO;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskStageVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.airag.infrastructure.entity.TaskStageEntity;
import com.airag.infrastructure.repository.TaskDeadLetterRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * 异步任务查询与回调接口。
 *
 * <p>设计依据：{@code RAG异步任务与状态机设计文档.md}、{@code RAG接口设计文档（HTTP-MCP）.md} §5.3</p>
 * <p>调用方通过此接口查询任务状态和详情；Python 侧通过此接口回调任务执行结果。</p>
 */
@RestController
@RequestMapping("/rag/tasks")
public class TaskController {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskController.class);

    private final TaskQueryUseCase taskQueryUseCase;
    private final KnowledgeItemTaskCallbackUseCase knowledgeItemTaskCallbackUseCase;
    private final DocumentProgressUseCase documentProgressUseCase;
    private final TaskStageRepository taskStageRepository;
    private final TaskDeadLetterRepository deadLetterRepository;
    private final CurrentIdentityProvider identityProvider;

    public TaskController(TaskQueryUseCase taskQueryUseCase,
                          KnowledgeItemTaskCallbackUseCase knowledgeItemTaskCallbackUseCase,
                          DocumentProgressUseCase documentProgressUseCase,
                          TaskStageRepository taskStageRepository,
                          TaskDeadLetterRepository deadLetterRepository,
                          CurrentIdentityProvider identityProvider) {
        this.taskQueryUseCase = taskQueryUseCase;
        this.knowledgeItemTaskCallbackUseCase = knowledgeItemTaskCallbackUseCase;
        this.documentProgressUseCase = documentProgressUseCase;
        this.taskStageRepository = taskStageRepository;
        this.deadLetterRepository = deadLetterRepository;
        this.identityProvider = identityProvider;
    }

    /**
     * 查询单个文档的入库进度（用户可查看自己有权访问的文档）。
     * 只返回标题/状态/进度/阶段统计/受控错误，不暴露 fileId、payload 等内部字段。
     */
    @GetMapping("/documents/{itemId}/progress")
    public ApiResponse<DocumentProgressVO> documentProgress(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(documentProgressUseCase.getByItem(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * 批量查询文档进度，供上传任务面板一次拉取。
     */
    @PostMapping("/documents/progress-batch")
    public ApiResponse<List<DocumentProgressVO>> documentProgressBatch(@RequestBody List<Long> itemIds) {
        return ApiResponse.success(documentProgressUseCase.listByItems(itemIds), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询任务阶段时间线（管理员专属，供全局任务中心使用）。
     */
    @GetMapping("/{taskCode}/stages")
    public ApiResponse<List<TaskStageVO>> stages(@PathVariable("taskCode") String taskCode) {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台管理员可查看全部任务阶段");
        }
        List<TaskStageEntity> entities = taskStageRepository.listByTaskCode(taskCode);
        List<TaskStageVO> result = new ArrayList<>();
        for (TaskStageEntity entity : entities) {
            TaskStageVO vo = new TaskStageVO();
            vo.setStage(entity.getStage());
            vo.setStageLabel(TaskStageRepository.label(entity.getStage()));
            vo.setStageOrder(entity.getStageOrder());
            vo.setStageStatus(entity.getStageStatus());
            vo.setProgress(entity.getProgress());
            vo.setOverallProgress(entity.getOverallProgress());
            vo.setMetrics(taskStageRepository.metricsAsMap(entity));
            vo.setErrorCode(entity.getErrorCode());
            vo.setErrorMessage(entity.getErrorMessage());
            if (entity.getStartedAt() != null) {
                vo.setStartedAt(entity.getStartedAt().toString());
            }
            if (entity.getFinishedAt() != null) {
                vo.setFinishedAt(entity.getFinishedAt().toString());
            }
            vo.setDurationMs(entity.getDurationMs());
            result.add(vo);
        }
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(required = false) Long itemId,
            @RequestParam(required = false) String taskStatus,
            @RequestParam(required = false) String taskType,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) String createdAtStart,
            @RequestParam(required = false) String createdAtEnd,
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "10") Integer pageSize) {
        requireAdmin();
        PageVO<TaskSummaryVO> pageVo = taskQueryUseCase.listPage(
            itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd, pageNo, pageSize);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", pageVo.getList());
        data.put("total", pageVo.getTotal());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> summary() {
        requireAdmin();
        return ApiResponse.success(taskQueryUseCase.summary(), TraceIdHolder.getOrCreate());
    }

    /**
     * 死信列表：失败卡片下钻查看重试耗尽/永久失败任务的原因与荷载。管理员专属。
     */
    @GetMapping("/dead-letters")
    public ApiResponse<Map<String, Object>> deadLetters(
            @RequestParam(value = "kbId", required = false) Long kbId,
            @RequestParam(value = "limit", defaultValue = "50") Integer limit) {
        requireAdmin();
        int size = (limit != null && limit > 0) ? Math.min(limit, 200) : 50;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", deadLetterRepository.listRecent(kbId, size));
        data.put("unreplayed", deadLetterRepository.countUnreplayed());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/{taskCode}")
    public ApiResponse<TaskDetailVO> get(@PathVariable("taskCode") String taskCode) {
        requireAdmin();
        return ApiResponse.success(taskQueryUseCase.get(taskCode), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{taskCode}/retry")
    public ApiResponse<TaskDetailVO> retry(@PathVariable("taskCode") String taskCode) {
        requireAdmin();
        LOGGER.info("【RAG任务】重试任务 | taskCode={}", taskCode);
        return ApiResponse.success(knowledgeItemTaskCallbackUseCase.retry(taskCode), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{taskCode}/cancel")
    public ApiResponse<Void> cancel(@PathVariable("taskCode") String taskCode) {
        requireAdmin();
        LOGGER.info("【RAG任务】取消任务 | taskCode={}", taskCode);
        taskQueryUseCase.cancel(taskCode);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 忽略失败任务：标记为 ignored，不再自动重试、不计入失败告警。管理员专属。
     */
    @PostMapping("/{taskCode}/ignore")
    public ApiResponse<Void> ignore(@PathVariable("taskCode") String taskCode) {
        requireAdmin();
        LOGGER.info("【RAG任务】忽略任务 | taskCode={}", taskCode);
        taskQueryUseCase.ignore(taskCode);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 全局任务中心门禁：任务表无 teamId、查询/统计均为全平台维度，
     * 仅平台管理员可访问；团队管理员看全平台任务属越权。
     */
    private void requireAdmin() {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台管理员可访问全局任务中心");
        }
    }
}
