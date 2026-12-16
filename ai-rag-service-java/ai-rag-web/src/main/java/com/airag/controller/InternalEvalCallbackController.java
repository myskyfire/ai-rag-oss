package com.airag.controller;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.EvalTaskCallbackRequest;
import com.airag.domain.eval.dto.EvalTaskCallbackCommand;
import com.airag.domain.eval.service.EvalDomainService;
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
 * 内部评测回调控制器，供 Python Worker 回调使用。
 *
 * <p>路径为 /internal/rag/eval/callback，仅经受控服务网关供内部 Worker 调用；应用层免用户登录，
 * 通过收件箱保留 callbackId 业务幂等。</p>
 */
@RestController
@RequestMapping("/internal/rag/eval")
public class InternalEvalCallbackController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalEvalCallbackController.class);
    private static final ObjectMapper CANONICAL_OBJECT_MAPPER = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
    private static final String INTERNAL_CALLBACK_CALLER = "internal-python-worker";

    private final EvalDomainService evalDomainService;
    private final CallbackInboxRepository callbackInboxRepository;

    public InternalEvalCallbackController(EvalDomainService evalDomainService,
                                          CallbackInboxRepository callbackInboxRepository) {
        this.evalDomainService = evalDomainService;
        this.callbackInboxRepository = callbackInboxRepository;
    }

    /**
     * 评测完成回调（Python 执行完成后回调 Java 内部接口）。
     */
    @PostMapping("/callback")
    @Transactional
    public ApiResponse<Void> handleCallback(HttpServletRequest servletRequest,
                                            @Valid @RequestBody EvalTaskCallbackRequest request) {
        LOGGER.info("【评测】收到回调 | callbackId={} | taskCode={} | status={} | completedCases={}",
                request.getCallbackId(), request.getTaskCode(), request.getTaskStatus(), request.getCompletedCases());
        CallbackInboxRepository.ClaimResult claimResult = callbackInboxRepository.claim(
                INTERNAL_CALLBACK_CALLER,
                request.getCallbackId(),
                CallbackInboxRepository.EVAL_CALLBACK,
                request.getTaskCode(),
                payloadDigest(request));
        if (claimResult == CallbackInboxRepository.ClaimResult.DUPLICATE) {
            LOGGER.info("【评测】重复 callbackId 已幂等忽略 | callbackId={} | taskCode={}",
                    request.getCallbackId(), request.getTaskCode());
            return ApiResponse.success(null, TraceIdHolder.getOrCreate());
        }
        if (claimResult == CallbackInboxRepository.ClaimResult.CONFLICT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "callbackId 已绑定到另一份回调内容");
        }
        EvalTaskCallbackCommand command = request.toCommand();
        evalDomainService.handleCallback(command);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private String payloadDigest(EvalTaskCallbackRequest request) {
        try {
            return CallbackInboxRepository.payloadDigest(CANONICAL_OBJECT_MAPPER.writeValueAsString(
                    java.util.Map.of(
                            "callbackId", request.getCallbackId(),
                            "taskCode", request.getTaskCode(),
                            "taskStatus", request.getTaskStatus(),
                            "totalCases", request.getTotalCases() == null ? 0 : request.getTotalCases(),
                            "completedCases", request.getCompletedCases() == null ? 0 : request.getCompletedCases(),
                            "metricSummary", request.getMetricSummary() == null ? "" : request.getMetricSummary(),
                            "errorMessage", request.getErrorMessage() == null ? "" : request.getErrorMessage(),
                            "caseResults", request.getCaseResults() == null ? java.util.List.of() : request.getCaseResults())));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("回调内容序列化失败", e);
        }
    }
}
