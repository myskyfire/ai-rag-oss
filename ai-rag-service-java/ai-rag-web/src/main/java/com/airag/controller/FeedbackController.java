package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.application.governance.FeedbackTicketBridge;
import com.airag.common.trace.TraceIdHolder;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.enums.FeedbackCategory;
import com.airag.domain.enums.FeedbackType;
import com.airag.domain.eval.dto.AddCaseCommand;
import com.airag.domain.eval.service.EvalDomainService;
import com.airag.domain.feedback.service.FeedbackRoutingService;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.eval.vo.EvalCaseVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.FeedbackLogEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.observability.AgentObservability;
import com.airag.infrastructure.repository.FeedbackLogRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
 * 用户反馈与运营 triage 接口。
 *
 * <p>身份从登录上下文派生，不信任 body 内的 userId；点赞/点踩按用户+queryLog 互斥，
 * report 走 dedupe key 幂等。</p>
 */
@RestController
@RequestMapping("/rag/feedback")
public class FeedbackController {

    private static final Logger LOGGER = LoggerFactory.getLogger(FeedbackController.class);

    private final FeedbackLogRepository feedbackLogRepository;
    private final QueryLogRepository queryLogRepository;
    private final UnifiedIdentityProvider unifiedIdentityProvider;
    private final EvalDomainService evalDomainService;
    private final AgentObservability observability;
    private final FeedbackRoutingService feedbackRoutingService;
    private final FeedbackTicketBridge feedbackTicketBridge;

    public FeedbackController(FeedbackLogRepository feedbackLogRepository,
                              QueryLogRepository queryLogRepository,
                              UnifiedIdentityProvider unifiedIdentityProvider,
                              EvalDomainService evalDomainService,
                              AgentObservability observability,
                              FeedbackRoutingService feedbackRoutingService,
                              FeedbackTicketBridge feedbackTicketBridge) {
        this.feedbackLogRepository = feedbackLogRepository;
        this.queryLogRepository = queryLogRepository;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
        this.evalDomainService = evalDomainService;
        this.observability = observability;
        this.feedbackRoutingService = feedbackRoutingService;
        this.feedbackTicketBridge = feedbackTicketBridge;
    }

    /**
     * 提交反馈：身份从登录上下文派生，不接受 body userId。
     */
    @PostMapping
    public ApiResponse<FeedbackLogEntity> submit(@Valid @RequestBody SubmitFeedbackRequest request) {
        Long userId = requireUserId();
        FeedbackType type = FeedbackType.fromCode(request.getFeedbackType());
        QueryLogEntity queryLog = requireQueryLog(request.getQueryLogId());

        // dedupe 粒度纳入 relatedItemId：同一查询的不同结果可分别反馈，各自定位文档 owner
        Long itemId = request.getRelatedItemId();
        String itemPart = itemId == null ? "" : ":" + itemId;
        String dedupeKey = userId + ":" + request.getQueryLogId() + itemPart + ":" + type.getCode();
        FeedbackLogEntity existing = feedbackLogRepository.findByDedupeKey(dedupeKey);
        if (existing != null) {
            // 幂等：相同绑定直接返回既有记录（点赞/点踩重复点击不重复入库）
            feedbackRoutingService.enrich(existing);
            feedbackTicketBridge.onFeedbackSubmitted(existing);
            return ApiResponse.success(existing, TraceIdHolder.getOrCreate());
        }

        // 点赞/点踩互斥：切换类型时更新既有相反类型记录
        FeedbackType opposite = type == FeedbackType.LIKE ? FeedbackType.DISLIKE
                : (type == FeedbackType.DISLIKE ? FeedbackType.LIKE : null);
        if (opposite != null) {
            String oppositeKey = userId + ":" + request.getQueryLogId() + itemPart + ":" + opposite.getCode();
            FeedbackLogEntity oppositeLog = feedbackLogRepository.findByDedupeKey(oppositeKey);
            if (oppositeLog != null) {
                oppositeLog.setFeedbackType(type);
                oppositeLog.setDedupeKey(dedupeKey);
                oppositeLog.setCategory(FeedbackCategory.fromCode(request.getCategory()).getCode());
                oppositeLog.setRelatedItemId(itemId);
                feedbackLogRepository.save(oppositeLog);
                publishScore(queryLog, type, request.getCategory());
                feedbackRoutingService.enrich(oppositeLog);
                feedbackTicketBridge.onFeedbackSubmitted(oppositeLog);
                LOGGER.info("【反馈】互斥切换反馈类型 | queryLogId={} | itemId={} | userId={} | type={}",
                        request.getQueryLogId(), itemId, userId, type.getCode());
                return ApiResponse.success(oppositeLog, TraceIdHolder.getOrCreate());
            }
        }

        FeedbackLogEntity log = new FeedbackLogEntity();
        log.setQueryLogId(request.getQueryLogId());
        log.setUserId(userId);
        log.setFeedbackType(type);
        log.setFeedbackText(request.getFeedbackText());
        log.setCategory(FeedbackCategory.fromCode(request.getCategory()).getCode());
        log.setRelatedItemId(itemId);
        log.setTriageStatus("new");
        log.setDedupeKey(dedupeKey);
        feedbackLogRepository.save(log);
        publishScore(queryLog, type, request.getCategory());
        feedbackRoutingService.enrich(log);
        feedbackTicketBridge.onFeedbackSubmitted(log);
        LOGGER.info("【反馈】反馈已保存 | feedbackId={} | queryLogId={} | itemId={} | category={}",
                log.getId(), request.getQueryLogId(), itemId, log.getCategory());
        return ApiResponse.success(log, TraceIdHolder.getOrCreate());
    }

    /**
     * 反馈列表（分页）。
     * <p>与 triage 队列的区别：本接口按提交时间倒序返回全部反馈，不带 triage 过滤；
     * 管理端分诊处理请使用 {@link #queue}。</p>
     */
    @GetMapping
    public ApiResponse<PageVO<FeedbackLogEntity>> list(
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        List<FeedbackLogEntity> items = feedbackLogRepository.findAll(pageNo, pageSize);
        items.forEach(feedbackRoutingService::enrich);
        long total = feedbackLogRepository.countAll();
        return ApiResponse.success(PageVO.of(pageNo, pageSize, total, items), TraceIdHolder.getOrCreate());
    }

    /**
     * 管理端 triage 队列（分页）。
     */
    @GetMapping("/queue")
    public ApiResponse<PageVO<FeedbackLogEntity>> queue(
            @RequestParam(required = false) String triageStatus,
            @RequestParam(required = false) String category,
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        requireAdmin();
        List<FeedbackLogEntity> items = feedbackLogRepository.findTriageQueue(
                triageStatus, category, pageNo, pageSize);
        items.forEach(feedbackRoutingService::enrich);
        long total = feedbackLogRepository.countTriageQueue(triageStatus, category);
        return ApiResponse.success(PageVO.of(pageNo, pageSize, total, items), TraceIdHolder.getOrCreate());
    }

    /**
     * 待处理（new）反馈数量，供管理端页面角标提醒。
     */
    @GetMapping("/queue/count")
    public ApiResponse<Long> queueCount(@RequestParam(required = false) String category) {
        requireAdmin();
        return ApiResponse.success(feedbackLogRepository.countTriageQueue("new", category),
                TraceIdHolder.getOrCreate());
    }

    /**
     * 反馈详情（含受控 query log 证据）。
     */
    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable("id") Long id) {
        requireAdmin();
        FeedbackLogEntity feedback = feedbackLogRepository.findById(id);
        if (feedback == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "反馈不存在");
        }
        feedbackRoutingService.enrich(feedback);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("feedback", feedback);
        if (feedback.getQueryLogId() != null) {
            data.put("queryLog", queryLogRepository.findById(feedback.getQueryLogId()));
        }
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /**
     * 批量 triage。
     */
    @PostMapping("/batch-triage")
    public ApiResponse<Void> batchTriage(@Valid @RequestBody BatchTriageRequest request) {
        Long reviewerId = requireUserId();
        requireAdmin();
        if (request.getFeedbackIds() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "feedbackIds is required");
        }
        for (Long feedbackId : request.getFeedbackIds()) {
            if (feedbackId == null) continue;
            feedbackLogRepository.updateTriage(feedbackId, request.getTriageStatus(), reviewerId,
                    request.getTriageReason(), request.getResolution(),
                    request.getRelatedItemId(), request.getRelatedItemVersion());
        }
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 转评测 Case（复用 EvalDomainService.addCase）。
     */
    @PostMapping("/{id}/convert-to-eval")
    public ApiResponse<EvalCaseVO> convertToEval(@PathVariable("id") Long id,
                                                 @RequestBody ConvertToEvalRequest request) {
        requireAdmin();
        FeedbackLogEntity feedback = feedbackLogRepository.findById(id);
        if (feedback == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "反馈不存在");
        }
        if (feedback.getEvalCaseId() != null) {
            throw new BizException(ErrorCodes.CONFLICT, "该反馈已转为评测用例");
        }
        QueryLogEntity queryLog = feedback.getQueryLogId() != null
                ? queryLogRepository.findById(feedback.getQueryLogId()) : null;
        if (queryLog == null || queryLog.getQueryText() == null || queryLog.getQueryText().isBlank()) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "反馈缺少可转评测的查询上下文");
        }

        AddCaseCommand command = new AddCaseCommand();
        command.setQuestion(queryLog.getQueryText());
        command.setExpectedDocIds(queryLog.getTopResultIds());
        command.setExpectedChunkIds(queryLog.getTopChunkIds());
        command.setExpectedAnswer(queryLog.getAnswerText());
        EvalCaseVO caseVO = evalDomainService.addCase(request.getDatasetId(), command);

        feedbackLogRepository.bindEvalCase(id, request.getDatasetId(), caseVO.getId());
        LOGGER.info("【反馈】转评测用例完成 | feedbackId={} | datasetId={} | caseId={}",
                id, request.getDatasetId(), caseVO.getId());
        return ApiResponse.success(caseVO, TraceIdHolder.getOrCreate());
    }

    /**
     * 把点赞/点踩映射成 Langfuse BOOLEAN score（1/0），traceId 取查询日志里的链路 ID。
     * 上报是 best-effort：observability 默认关闭，开启但上报失败也不影响反馈入库。
     */
    private void publishScore(QueryLogEntity queryLog, FeedbackType type, String category) {
        double value = type == FeedbackType.LIKE ? 1d : 0d;
        observability.publishScore(
            queryLog.getTraceId(),
            "user_feedback",
            value,
            category == null || category.isBlank() ? type.getCode() : category);
    }

    private Long requireUserId() {
        Long userId = unifiedIdentityProvider.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        return userId;
    }

    private void requireAdmin() {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可执行该操作");
        }
    }

    private QueryLogEntity requireQueryLog(Long queryLogId) {
        if (queryLogId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "queryLogId is required");
        }
        QueryLogEntity queryLog = queryLogRepository.findById(queryLogId);
        if (queryLog == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "查询日志不存在");
        }
        return queryLog;
    }

    // ==================== 请求模型 ====================

    public static class SubmitFeedbackRequest {
        @NotNull(message = "queryLogId is required")
        private Long queryLogId;
        @NotNull(message = "feedbackType is required")
        private String feedbackType;
        private String category;
        private String feedbackText;
        private Long relatedItemId;

        public Long getQueryLogId() { return queryLogId; }
        public void setQueryLogId(Long queryLogId) { this.queryLogId = queryLogId; }
        public String getFeedbackType() { return feedbackType; }
        public void setFeedbackType(String feedbackType) { this.feedbackType = feedbackType; }
        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
        public String getFeedbackText() { return feedbackText; }
        public void setFeedbackText(String feedbackText) { this.feedbackText = feedbackText; }
        public Long getRelatedItemId() { return relatedItemId; }
        public void setRelatedItemId(Long relatedItemId) { this.relatedItemId = relatedItemId; }
    }

    public static class BatchTriageRequest {
        @NotNull(message = "feedbackIds is required")
        private List<Long> feedbackIds;
        @NotNull(message = "triageStatus is required")
        private String triageStatus;
        private String triageReason;
        private String resolution;
        private Long relatedItemId;
        private String relatedItemVersion;

        public List<Long> getFeedbackIds() { return feedbackIds; }
        public void setFeedbackIds(List<Long> feedbackIds) { this.feedbackIds = feedbackIds; }
        public String getTriageStatus() { return triageStatus; }
        public void setTriageStatus(String triageStatus) { this.triageStatus = triageStatus; }
        public String getTriageReason() { return triageReason; }
        public void setTriageReason(String triageReason) { this.triageReason = triageReason; }
        public String getResolution() { return resolution; }
        public void setResolution(String resolution) { this.resolution = resolution; }
        public Long getRelatedItemId() { return relatedItemId; }
        public void setRelatedItemId(Long relatedItemId) { this.relatedItemId = relatedItemId; }
        public String getRelatedItemVersion() { return relatedItemVersion; }
        public void setRelatedItemVersion(String relatedItemVersion) { this.relatedItemVersion = relatedItemVersion; }
    }

    public static class ConvertToEvalRequest {
        @NotNull(message = "datasetId is required")
        private Long datasetId;
        public Long getDatasetId() { return datasetId; }
        public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    }
}
