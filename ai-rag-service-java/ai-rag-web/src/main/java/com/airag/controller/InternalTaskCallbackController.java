package com.airag.controller;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.application.item.KnowledgeItemTaskCallbackUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.TaskCallbackRequest;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内部服务回调控制器，供 Python Worker 回调使用。
 *
 * <p>设计依据：{@code RAG内部接口协议（Java↔Python）.md}、{@code RAG接口设计文档（HTTP-MCP）.md} §7-§8</p>
 * <p>路径为 /internal/rag/tasks/callback，仅内网调用，不对外暴露。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@RestController
@RequestMapping("/internal/rag/tasks")
public class InternalTaskCallbackController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalTaskCallbackController.class);
    private static final ObjectMapper CANONICAL_OBJECT_MAPPER = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
    private static final String INTERNAL_CALLBACK_CALLER = "internal-python-worker";

    private final KnowledgeItemTaskCallbackUseCase callbackUseCase;
    private final CallbackInboxRepository callbackInboxRepository;

    public InternalTaskCallbackController(KnowledgeItemTaskCallbackUseCase callbackUseCase,
                                          CallbackInboxRepository callbackInboxRepository) {
        this.callbackUseCase = callbackUseCase;
        this.callbackInboxRepository = callbackInboxRepository;
    }

    /**
     * 接收 Python Worker 的任务执行结果回调。
     *
     * @param request 回调请求体
     * @return 更新后的任务详情
     */
    @PostMapping("/callback")
    @Transactional
    public ApiResponse<TaskDetailVO> callback(HttpServletRequest servletRequest,
                                               @Valid @RequestBody TaskCallbackRequest request) {
        // 沿用 Python 传过来的 trace_id，保证全链路一致
        if (request.getTraceId() != null && !request.getTraceId().isEmpty()) {
            TraceIdHolder.set(request.getTraceId());
        }
        LOGGER.info("【回调】收到Python Worker回调 | callbackId={} | taskCode={} | taskStatus={} | traceId={}",
                request.getCallbackId(), request.getTaskCode(), request.getTaskStatus(), request.getTraceId());
        CallbackInboxRepository.ClaimResult claimResult = callbackInboxRepository.claim(
                INTERNAL_CALLBACK_CALLER,
                request.getCallbackId(),
                CallbackInboxRepository.TASK_CALLBACK,
                request.getTaskCode(),
                payloadDigest(request));
        if (claimResult == CallbackInboxRepository.ClaimResult.DUPLICATE) {
            LOGGER.info("【回调】重复 callbackId 已幂等忽略 | callbackId={} | taskCode={}",
                    request.getCallbackId(), request.getTaskCode());
            return ApiResponse.success(null, TraceIdHolder.getOrCreate());
        }
        if (claimResult == CallbackInboxRepository.ClaimResult.CONFLICT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "callbackId 已绑定到另一份回调内容");
        }
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setCallbackId(request.getCallbackId());
        command.setTaskCode(request.getTaskCode());
        command.setTaskStatus(request.getTaskStatus());
        command.setDetail(request.getDetail());
        TaskDetailVO result = callbackUseCase.accept(command);
        LOGGER.info("【回调】回调处理完成 | taskCode={} | taskStatus={}",
                result.getTaskCode(), result.getTaskStatus());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    private String payloadDigest(TaskCallbackRequest request) {
        try {
            return CallbackInboxRepository.payloadDigest(CANONICAL_OBJECT_MAPPER.writeValueAsString(
                    java.util.Map.of(
                            "callbackId", request.getCallbackId(),
                            "taskCode", request.getTaskCode(),
                            "taskStatus", request.getTaskStatus(),
                            "detail", request.getDetail() == null ? java.util.Map.of() : request.getDetail(),
                            "traceId", request.getTraceId() == null ? "" : request.getTraceId())));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("回调内容序列化失败", e);
        }
    }
}
