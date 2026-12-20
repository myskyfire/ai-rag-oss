package com.airag.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.airag.application.model.ModelUseCase;
import com.airag.application.quota.TrialQuotaUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.domain.model.dto.ModelTestRequest;
import com.airag.domain.model.dto.TrialQuotaCommand;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * 平台试用模型池与试用额度管理接口（仅平台管理员）。
 *
 * <p>试用模型由平台统一登记 Key 与 Base URL（source=trial，全局归属），
 * 各团队无需自带 Key 即可按平台额度使用；团队自带 Key 模型不在此管理。</p>
 */
@RestController
@RequestMapping("/rag/trial")
public class TrialModelController {

    private static final Logger LOGGER = LoggerFactory.getLogger(TrialModelController.class);

    private final ModelUseCase modelUseCase;
    private final TrialQuotaUseCase trialQuotaUseCase;

    public TrialModelController(ModelUseCase modelUseCase, TrialQuotaUseCase trialQuotaUseCase) {
        this.modelUseCase = modelUseCase;
        this.trialQuotaUseCase = trialQuotaUseCase;
    }

    private void requirePlatformAdmin() {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台管理员可管理试用模型池");
        }
    }

    // ══════════════ 试用模型池 ══════════════

    /** 试用模型列表 */
    @GetMapping("/models")
    @SaCheckLogin
    public ApiResponse<List<ModelVO>> listModels() {
        requirePlatformAdmin();
        return ApiResponse.success(modelUseCase.listTrial(), TraceIdHolder.getOrCreate());
    }

    /** 新增试用模型 */
    @PostMapping("/models")
    @SaCheckLogin
    public ApiResponse<ModelVO> createModel(@RequestBody CreateModelCommand command) {
        requirePlatformAdmin();
        LOGGER.info("【试用模型】新增 | modelCode={} | modelType={}", command.getModelCode(), command.getModelType());
        return ApiResponse.success(modelUseCase.createTrial(command), TraceIdHolder.getOrCreate());
    }

    /** 保存前用临时参数测试试用模型连通性（不落库，明文 key 仅本次使用） */
    @PostMapping("/models/test")
    @SaCheckLogin
    public ApiResponse<ModelConnectionTestResult> testModel(@RequestBody ModelTestRequest request) {
        requirePlatformAdmin();
        LOGGER.info("【试用模型】临时参数测试连接 | modelCode={} | modelType={}",
                request == null ? null : request.getModelCode(), request == null ? null : request.getModelType());
        return ApiResponse.success(modelUseCase.testConnectionDirect(request), TraceIdHolder.getOrCreate());
    }

    /** 删除/停用试用模型 */
    @DeleteMapping("/models/{id}")
    @SaCheckLogin
    public ApiResponse<Void> deleteModel(@PathVariable("id") Long id) {
        requirePlatformAdmin();
        LOGGER.info("【试用模型】删除 | modelId={}", id);
        modelUseCase.deleteTrial(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 启停试用模型 */
    @PutMapping("/models/{id}/enabled")
    @SaCheckLogin
    public ApiResponse<ModelVO> setEnabled(@PathVariable("id") Long id,
                                           @RequestParam("enabled") Integer enabled) {
        requirePlatformAdmin();
        return ApiResponse.success(modelUseCase.setTrialEnabled(id, enabled), TraceIdHolder.getOrCreate());
    }

    // ══════════════ 试用额度配置 ══════════════

    /** 额度配置列表 */
    @GetMapping("/quota")
    @SaCheckLogin
    public ApiResponse<List<Map<String, Object>>> listQuota() {
        requirePlatformAdmin();
        return ApiResponse.success(trialQuotaUseCase.listQuotas(), TraceIdHolder.getOrCreate());
    }

    /** 新增/更新额度配置（按 modelType upsert） */
    @PostMapping("/quota")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> upsertQuota(@RequestBody TrialQuotaCommand command) {
        requirePlatformAdmin();
        LOGGER.info("【试用额度】配置 | modelType={} | daily={} | monthly={} | mode={}",
                command.getModelType(), command.getDailyTokenLimit(),
                command.getMonthlyTokenLimit(), command.getMode());
        return ApiResponse.success(trialQuotaUseCase.upsertQuota(command), TraceIdHolder.getOrCreate());
    }

    /** 删除额度配置 */
    @DeleteMapping("/quota/{id}")
    @SaCheckLogin
    public ApiResponse<Void> deleteQuota(@PathVariable("id") Long id) {
        requirePlatformAdmin();
        trialQuotaUseCase.deleteQuota(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 平台视角：全部团队试用用量明细 */
    @GetMapping("/usage")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> platformUsage(
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        requirePlatformAdmin();
        return ApiResponse.success(trialQuotaUseCase.usage(null, limit), TraceIdHolder.getOrCreate());
    }

    // ══════════════ 团队视角（登录用户查本团队）══════════════

    /** 团队自查：本团队的试用额度用量与上限 */
    @GetMapping("/my-usage")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> myUsage(
            @RequestParam(required = false) String modelType) {
        Long teamId = PermissionHelper.getCurrentUserTeamId();
        String type = modelType != null && !modelType.isBlank() ? modelType : "llm";
        return ApiResponse.success(trialQuotaUseCase.teamUsage(teamId, type), TraceIdHolder.getOrCreate());
    }

    /** 团队自查：本团队试用用量明细（强制按会话团队过滤，防越权） */
    @GetMapping("/my-usage/detail")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> myUsageDetail(
            @RequestParam(required = false, defaultValue = "100") Integer limit) {
        Long teamId = PermissionHelper.getCurrentUserTeamId();
        return ApiResponse.success(trialQuotaUseCase.usage(teamId, limit), TraceIdHolder.getOrCreate());
    }
}
