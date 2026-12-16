package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.tuning.dto.TuningTaskCallbackCommand;
import com.airag.domain.tuning.service.TuningDomainService;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 内部微调回调控制器，供 Python TuningRunner 回调使用。
 *
 * <p>路径为 /internal/rag/tuning/callback，与评测回调一致：经受控服务网关调用、
 * 应用层免用户登录、收件箱保留 callbackId 业务幂等。</p>
 */
@RestController
@RequestMapping("/internal/rag/tuning")
public class InternalTuningCallbackController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalTuningCallbackController.class);
    private static final String INTERNAL_CALLBACK_CALLER = "internal-python-worker";

    private final TuningDomainService tuningDomainService;
    private final CallbackInboxRepository callbackInboxRepository;

    public InternalTuningCallbackController(TuningDomainService tuningDomainService,
                                           CallbackInboxRepository callbackInboxRepository) {
        this.tuningDomainService = tuningDomainService;
        this.callbackInboxRepository = callbackInboxRepository;
    }

    /**
     * 微调完成回调（Python 搜索完成后回调 Java 内部接口）。
     */
    @PostMapping("/callback")
    @Transactional
    public ApiResponse<Void> handleCallback(@RequestBody TuningCallbackRequest request) {
        LOGGER.info("【微调】收到回调 | callbackId={} | taskCode={} | status={} | completedTrials={}",
                request.getCallbackId(), request.getTaskCode(), request.getTaskStatus(),
                request.getCompletedTrials());

        CallbackInboxRepository.ClaimResult claimResult = callbackInboxRepository.claim(
                INTERNAL_CALLBACK_CALLER,
                request.getCallbackId(),
                CallbackInboxRepository.EVAL_CALLBACK,
                request.getTaskCode(),
                payloadDigest(request));
        if (claimResult == CallbackInboxRepository.ClaimResult.DUPLICATE) {
            LOGGER.info("【微调】重复 callbackId 已幂等忽略 | callbackId={} | taskCode={}",
                    request.getCallbackId(), request.getTaskCode());
            return ApiResponse.success(null, TraceIdHolder.getOrCreate());
        }
        if (claimResult == CallbackInboxRepository.ClaimResult.CONFLICT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "callbackId 已绑定到另一份回调内容");
        }

        TuningTaskCallbackCommand command = new TuningTaskCallbackCommand();
        command.setCallbackId(request.getCallbackId());
        command.setTaskCode(request.getTaskCode());
        command.setTaskStatus(request.getTaskStatus());
        command.setCompletedTrials(request.getCompletedTrials());
        command.setBestParams(request.getBestParams());
        command.setBestScore(request.getBestScore());
        command.setBestMetrics(request.getBestMetrics());
        command.setTrialResults(request.getTrialResults());
        command.setErrorMessage(request.getErrorMessage());
        tuningDomainService.handleCallback(command);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private String payloadDigest(TuningCallbackRequest request) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("callbackId", request.getCallbackId());
        canonical.put("taskCode", request.getTaskCode());
        canonical.put("taskStatus", request.getTaskStatus());
        canonical.put("completedTrials", request.getCompletedTrials());
        canonical.put("bestParams", request.getBestParams());
        canonical.put("bestScore", request.getBestScore());
        return CallbackInboxRepository.payloadDigest(String.valueOf(canonical));
    }

    /** 微调回调请求体。 */
    public static class TuningCallbackRequest {
        private String callbackId;
        private String taskCode;
        private String taskStatus;
        private Integer completedTrials;
        private Map<String, Object> bestParams;
        private Double bestScore;
        private Map<String, Object> bestMetrics;
        private List<Map<String, Object>> trialResults;
        private String errorMessage;

        public String getCallbackId() { return callbackId; }
        public void setCallbackId(String callbackId) { this.callbackId = callbackId; }
        public String getTaskCode() { return taskCode; }
        public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
        public String getTaskStatus() { return taskStatus; }
        public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }
        public Integer getCompletedTrials() { return completedTrials; }
        public void setCompletedTrials(Integer completedTrials) { this.completedTrials = completedTrials; }
        public Map<String, Object> getBestParams() { return bestParams; }
        public void setBestParams(Map<String, Object> bestParams) { this.bestParams = bestParams; }
        public Double getBestScore() { return bestScore; }
        public void setBestScore(Double bestScore) { this.bestScore = bestScore; }
        public Map<String, Object> getBestMetrics() { return bestMetrics; }
        public void setBestMetrics(Map<String, Object> bestMetrics) { this.bestMetrics = bestMetrics; }
        public List<Map<String, Object>> getTrialResults() { return trialResults; }
        public void setTrialResults(List<Map<String, Object>> trialResults) { this.trialResults = trialResults; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    }
}
