package com.airag.controller;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.tuning.dto.CreateTuningTaskCommand;
import com.airag.domain.tuning.service.TuningDomainService;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 参数微调实验接口（自动化参数搜索，评测设计文档 §10）。
 *
 * <p>创建任务 → Python TuningRunner 搜索 → 回调写回最优参数 → 详情/列表查询。</p>
 */
@RestController
@RequestMapping("/rag/tuning")
public class TuningController {

    private static final Logger LOGGER = LoggerFactory.getLogger(TuningController.class);

    private final TuningDomainService tuningDomainService;

    public TuningController(TuningDomainService tuningDomainService) {
        this.tuningDomainService = tuningDomainService;
    }

    /**
     * 创建并触发微调任务。
     *
     * <p>请求体：{datasetId, kbId?, searchSpace, nTrials?}。
     * searchSpace 例：{"top_k":{"type":"int","low":5,"high":30},
     * "search_mode":{"type":"categorical","choices":["hybrid","vector","keyword"]}}</p>
     */
    @PostMapping
    public ApiResponse<Object> createTask(@Valid @RequestBody CreateTuningTaskRequest request) {
        requirePlatformAdmin();
        Long userId = PermissionHelper.getCurrentUserId();
        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(request.getDatasetId());
        command.setKbId(request.getKbId());
        command.setSearchSpace(request.getSearchSpace());
        command.setNTrials(request.getNTrials());
        LOGGER.info("【微调】创建任务 | datasetId={} | nTrials={} | userId={}",
                request.getDatasetId(), request.getNTrials(), userId);
        return ApiResponse.success(tuningDomainService.createTask(command, userId),
                TraceIdHolder.getOrCreate());
    }

    /** 任务详情（含最优参数与全部试验结果）。 */
    @GetMapping("/{id}")
    public ApiResponse<Object> getTask(@PathVariable("id") Long id) {
        requirePlatformAdmin();
        return ApiResponse.success(tuningDomainService.getTaskDetail(id), TraceIdHolder.getOrCreate());
    }

    /** 任务分页列表。 */
    @GetMapping
    public ApiResponse<Object> listTasks(@RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
                                         @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        requirePlatformAdmin();
        Map<String, Object> result = tuningDomainService.listTasks(pageNo, Math.min(pageSize, 100));
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 参数微调为平台级能力（会消耗平台算力跑测试集），团队 owner/admin 不可访问。 */
    private void requirePlatformAdmin() {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台管理员可执行该操作");
        }
    }

    /** 创建微调任务请求体。 */
    public static class CreateTuningTaskRequest {
        private Long datasetId;
        private Long kbId;
        private String searchSpace;
        private Integer nTrials;

        public Long getDatasetId() { return datasetId; }
        public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getSearchSpace() { return searchSpace; }
        public void setSearchSpace(String searchSpace) { this.searchSpace = searchSpace; }
        public Integer getNTrials() { return nTrials; }
        public void setNTrials(Integer nTrials) { this.nTrials = nTrials; }
    }
}
