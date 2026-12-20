package com.airag.controller;

import com.airag.application.ops.UnifiedObservabilityUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * G10 统一可观测查询接口（管理员专用）。
 *
 * <p>按 traceId 聚合 Langfuse 深链 + log_query + 审计 + 诊断快照，供运维排障一站跳转。
 * 只做聚合查询，不落新存储；缺数据返回空列表。低敏：只返回 ID/动作/状态/计数/时间，
 * 审计与日志正文由各自原有受控接口提供，本接口不放大数据面。</p>
 */
@RestController
@RequestMapping("/rag/ops/observability")
public class UnifiedObservabilityController {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnifiedObservabilityController.class);

    private final UnifiedObservabilityUseCase useCase;

    public UnifiedObservabilityController(UnifiedObservabilityUseCase useCase) {
        this.useCase = useCase;
    }

    /** 按 traceId 查询统一视图。 */
    @GetMapping("/by-trace")
    public ApiResponse<Map<String, Object>> byTrace(
            @RequestParam String traceId,
            @RequestParam(required = false, defaultValue = "20") Integer limit) {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台管理员可查看统一可观测视图");
        }
        LOGGER.info("【统一可观测】trace 聚合查询 | traceId={} | limit={}", traceId, limit);
        Map<String, Object> view = useCase.byTraceId(traceId, limit == null ? 20 : limit);
        return ApiResponse.success(view, TraceIdHolder.getOrCreate());
    }
}
