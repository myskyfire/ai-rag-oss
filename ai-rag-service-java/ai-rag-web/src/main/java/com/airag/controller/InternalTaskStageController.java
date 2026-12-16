package com.airag.controller;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.TaskStageReportRequest;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内部服务阶段事件上报端点，供 Python Worker 在 ingest 管线各阶段调用。
 *
 * <p>与 {@link InternalTaskCallbackController} 的终态回调分离：阶段事件只写入
 * kb_task_stage 时间线，不改变任务状态机。通过 callbackId 幂等收件箱去重，
 * 网络重试不会产生重复阶段。</p>
 */
@RestController
@RequestMapping("/internal/rag/tasks")
public class InternalTaskStageController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalTaskStageController.class);
    private static final ObjectMapper CANONICAL_OBJECT_MAPPER = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
    private static final String INTERNAL_CALLER = "internal-python-worker";

    private final TaskStageRepository taskStageRepository;
    private final CallbackInboxRepository callbackInboxRepository;

    public InternalTaskStageController(TaskStageRepository taskStageRepository,
                                       CallbackInboxRepository callbackInboxRepository) {
        this.taskStageRepository = taskStageRepository;
        this.callbackInboxRepository = callbackInboxRepository;
    }

    @PostMapping("/stages")
    public ApiResponse<Map<String, Object>> report(HttpServletRequest servletRequest,
                                                    @Valid @RequestBody TaskStageReportRequest request) {
        if (request.getTraceId() != null && !request.getTraceId().isEmpty()) {
            TraceIdHolder.set(request.getTraceId());
        }
        if (!TaskStageRepository.isKnownStage(request.getStage())) {
            LOGGER.warn("【阶段上报】未知阶段，忽略 | taskCode={} | stage={}", request.getTaskCode(), request.getStage());
            return ApiResponse.success(Map.of("accepted", false, "reason", "unknown_stage"),
                    TraceIdHolder.getOrCreate());
        }
        String status = request.getStageStatus();
        if (!"running".equals(status) && !"success".equals(status)
                && !"failed".equals(status) && !"skipped".equals(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid stageStatus");
        }

        CallbackInboxRepository.ClaimResult claim = callbackInboxRepository.claim(
                INTERNAL_CALLER,
                request.getCallbackId(),
                CallbackInboxRepository.TASK_STAGE_CALLBACK,
                request.getTaskCode(),
                payloadDigest(request));
        if (claim == CallbackInboxRepository.ClaimResult.DUPLICATE) {
            return ApiResponse.success(Map.of("accepted", false, "reason", "duplicate"),
                    TraceIdHolder.getOrCreate());
        }
        if (claim == CallbackInboxRepository.ClaimResult.CONFLICT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "callbackId 已绑定到另一份阶段事件");
        }

        taskStageRepository.report(
                request.getTaskCode(),
                request.getStage(),
                status,
                request.getProgress() == null ? 0 : request.getProgress(),
                request.getMetrics(),
                request.getErrorCode(),
                request.getErrorMessage());
        LOGGER.info("【阶段上报】已记录 | taskCode={} | stage={} | status={} | progress={}",
                request.getTaskCode(), request.getStage(), status, request.getProgress());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accepted", true);
        data.put("taskCode", request.getTaskCode());
        data.put("stage", request.getStage());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    private String payloadDigest(TaskStageReportRequest request) {
        try {
            return CallbackInboxRepository.payloadDigest(CANONICAL_OBJECT_MAPPER.writeValueAsString(
                    Map.of(
                            "callbackId", request.getCallbackId(),
                            "taskCode", request.getTaskCode(),
                            "stage", request.getStage(),
                            "stageStatus", request.getStageStatus(),
                            "progress", request.getProgress() == null ? 0 : request.getProgress(),
                            "metrics", request.getMetrics() == null ? Map.of() : request.getMetrics(),
                            "errorCode", request.getErrorCode() == null ? "" : request.getErrorCode(),
                            "errorMessage", request.getErrorMessage() == null ? "" : request.getErrorMessage())));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("阶段事件序列化失败", e);
        }
    }
}
