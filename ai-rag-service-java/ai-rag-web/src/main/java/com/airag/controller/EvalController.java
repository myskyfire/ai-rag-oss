package com.airag.controller;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.eval.dto.AddCaseCommand;
import com.airag.domain.eval.dto.CreateDatasetCommand;
import com.airag.domain.eval.dto.CreateTaskCommand;
import com.airag.domain.eval.dto.ImportFromLogsCommand;
import com.airag.domain.eval.dto.ImportGoldCommand;
import com.airag.application.eval.EvalCandidateUseCase;
import com.airag.domain.eval.service.EvalDomainService;
import com.airag.domain.eval.vo.EvalCaseVO;
import com.airag.domain.eval.vo.EvalDatasetVO;
import com.airag.domain.eval.vo.EvalResultVO;
import com.airag.domain.eval.vo.EvalTaskVO;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 评测体系控制器。
 *
 * <p>提供数据集 CRUD、用例管理、任务管理、回调等 REST 接口。</p>
 */
@RestController
@RequestMapping("/rag/eval")
public class EvalController {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvalController.class);

    private final EvalDomainService evalDomainService;
    private final EvalCandidateUseCase evalCandidateUseCase;
    private final UnifiedIdentityProvider unifiedIdentityProvider;

    public EvalController(EvalDomainService evalDomainService,
                          EvalCandidateUseCase evalCandidateUseCase,
                          UnifiedIdentityProvider unifiedIdentityProvider) {
        this.evalDomainService = evalDomainService;
        this.evalCandidateUseCase = evalCandidateUseCase;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
    }

    // ==================== 候选池（自动发现，人工审核） ====================

    @PostMapping("/candidates/from-query-log/{queryLogId}")
    public ApiResponse<?> createCandidate(@PathVariable Long queryLogId,
                                          @RequestParam(required = false, defaultValue = "manual_review") String reasonCode) {
        requireAdmin();
        return ApiResponse.success(evalCandidateUseCase.createFromQueryLog(queryLogId, reasonCode), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/candidates")
    public ApiResponse<?> listCandidates(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) Long kbId,
                                         @RequestParam(defaultValue = "1") Integer pageNo,
                                         @RequestParam(defaultValue = "20") Integer pageSize) {
        requireAdmin();
        return ApiResponse.success(evalCandidateUseCase.list(status, kbId, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/candidates/{id}")
    public ApiResponse<?> getCandidate(@PathVariable Long id) { requireAdmin(); return ApiResponse.success(evalCandidateUseCase.get(id), TraceIdHolder.getOrCreate()); }

    @PostMapping("/candidates/{id}/triage")
    public ApiResponse<Void> triageCandidate(@PathVariable Long id, @RequestBody CandidateTriageRequest request) {
        requireAdmin(); evalCandidateUseCase.triage(id, request.getStatus(), PermissionHelper.getCurrentUserId(), request.getReviewReason()); return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    @PostMapping("/candidates/{id}/convert")
    public ApiResponse<EvalCaseVO> convertCandidate(@PathVariable Long id, @RequestBody CandidateConvertRequest request) {
        requireAdmin(); return ApiResponse.success(evalCandidateUseCase.convert(id, request.getDatasetId(), request.toAddCaseCommand()), TraceIdHolder.getOrCreate());
    }

    public static class CandidateTriageRequest { private String status; private String reviewReason; public String getStatus(){return status;} public void setStatus(String v){status=v;} public String getReviewReason(){return reviewReason;} public void setReviewReason(String v){reviewReason=v;} }
    public static class CandidateConvertRequest { private Long datasetId; private String question; private String expectedAnswer; private String expectedDocIds; private String expectedChunkIds; private String difficulty; public Long getDatasetId(){return datasetId;} public void setDatasetId(Long v){datasetId=v;} public void setQuestion(String v){question=v;} public void setExpectedAnswer(String v){expectedAnswer=v;} public void setExpectedDocIds(String v){expectedDocIds=v;} public void setExpectedChunkIds(String v){expectedChunkIds=v;} public void setDifficulty(String v){difficulty=v;} public com.airag.domain.eval.dto.AddCaseCommand toAddCaseCommand(){var c=new com.airag.domain.eval.dto.AddCaseCommand();c.setQuestion(question);c.setExpectedAnswer(expectedAnswer);c.setExpectedDocIds(expectedDocIds);c.setExpectedChunkIds(expectedChunkIds);c.setDifficulty(difficulty);return c;} }

    /** D1：评测为平台级能力，团队 owner/admin 不可访问候选池。 */
    private void requireAdmin() { if (!PermissionHelper.isPlatformAdmin()) throw new com.airag.common.exception.BizException(com.airag.common.constant.ErrorCodes.FORBIDDEN, "仅平台管理员可执行该操作"); }

    // ==================== 数据集管理 ====================

    /**
     * 创建评测数据集。
     */
    @PostMapping("/datasets")
    public ApiResponse<EvalDatasetVO> createDataset(@Valid @RequestBody CreateDatasetCommand command) {
        requireAdmin();
        LOGGER.info("【评测】创建数据集请求 | datasetName={}", command.getDatasetName());
        Long userId = PermissionHelper.getCurrentUserId();
        return ApiResponse.success(evalDomainService.createDataset(command, userId), TraceIdHolder.getOrCreate());
    }

    /**
     * 分页列出数据集。
     */
    @GetMapping("/datasets")
    public ApiResponse<PageVO<EvalDatasetVO>> listDatasets(
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.listDatasets(pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取数据集详情。
     */
    @GetMapping("/datasets/{id}")
    public ApiResponse<EvalDatasetVO> getDatasetDetail(@PathVariable("id") Long id) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.getDatasetDetail(id), TraceIdHolder.getOrCreate());
    }

    /**
     * 删除数据集（级联删除用例、标签、任务和结果）。
     */
    @DeleteMapping("/datasets/{id}")
    public ApiResponse<Void> deleteDataset(@PathVariable("id") Long id) {
        requireAdmin();
        LOGGER.info("【评测】删除数据集请求 | datasetId={}", id);
        evalDomainService.deleteDataset(id);
        LOGGER.info("【评测】数据集已删除 | id={}", id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 一键导入官方基准集（gold-portable，124 条语义锚点用例）。
     */
    @PostMapping("/datasets/import-gold")
    public ApiResponse<EvalDatasetVO> importGold(@Valid @RequestBody ImportGoldCommand command) {
        requireAdmin();
        LOGGER.info("【评测】导入官方基准集请求 | datasetName={}", command.getDatasetName());
        Long userId = PermissionHelper.getCurrentUserId();
        return ApiResponse.success(evalDomainService.importGoldDataset(command, userId), TraceIdHolder.getOrCreate());
    }

    /**
     * 从查询日志发现候选（P0-2：只进候选池，需人工审核后才能成为正式用例）。
     */
    @PostMapping("/datasets/import-from-logs")
    public ApiResponse<Integer> importFromLogs(@RequestBody ImportFromLogsCommand command) {
        requireAdmin();
        int discovered = evalCandidateUseCase.discoverFromLogs(command);
        LOGGER.info("【评测】从日志发现候选完成 | datasetId={} | count={}", command.getDatasetId(), discovered);
        return ApiResponse.success(discovered, TraceIdHolder.getOrCreate());
    }

    // ==================== 用例管理 ====================

    /**
     * 获取数据集的用例列表。
     */
    @GetMapping("/datasets/{id}/cases")
    public ApiResponse<List<EvalCaseVO>> listCases(@PathVariable("id") Long datasetId) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.listCases(datasetId), TraceIdHolder.getOrCreate());
    }

    /**
     * 为数据集添加用例。
     */
    @PostMapping("/datasets/{id}/cases")
    public ApiResponse<EvalCaseVO> addCase(@PathVariable("id") Long datasetId,
                                           @Valid @RequestBody AddCaseCommand command) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.addCase(datasetId, command), TraceIdHolder.getOrCreate());
    }

    /**
     * 为用例添加标签。
     */
    @PostMapping("/cases/{id}/labels")
    public ApiResponse<Void> addLabel(@PathVariable("id") Long caseId,
                                      @RequestBody AddCaseCommand command) {
        requireAdmin();
        evalDomainService.addLabel(caseId, command.getLabelName(), command.getLabelValue());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ==================== 任务管理 ====================

    /**
     * 创建评测任务。
     */
    @PostMapping("/tasks")
    public ApiResponse<EvalTaskVO> createTask(@Valid @RequestBody CreateTaskCommand command) {
        requireAdmin();
        LOGGER.info("【评测】创建评测任务请求 | datasetId={}", command.getDatasetId());
        Long userId = PermissionHelper.getCurrentUserId();
        return ApiResponse.success(evalDomainService.createTask(command, userId), TraceIdHolder.getOrCreate());
    }

    /**
     * 分页列出任务。
     */
    @GetMapping("/tasks")
    public ApiResponse<PageVO<EvalTaskVO>> listTasks(
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.listTasks(pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取任务详情。
     */
    @GetMapping("/tasks/{id}")
    public ApiResponse<EvalTaskVO> getTaskDetail(@PathVariable("id") Long id) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.getTaskDetail(id), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取任务的评测结果列表（分页）。
     */
    @GetMapping("/tasks/{id}/results")
    public ApiResponse<PageVO<EvalResultVO>> getTaskResults(
            @PathVariable("id") Long id,
            @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(value = "pageSize", required = false, defaultValue = "50") Integer pageSize) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.getTaskResults(id, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 取消评测任务。
     */
    @PostMapping("/tasks/{id}/cancel")
    public ApiResponse<Void> cancelTask(@PathVariable("id") Long id) {
        requireAdmin();
        evalDomainService.cancelTask(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 授权用户 promote 基线。
     */
    @PostMapping("/tasks/{id}/promote-baseline")
    public ApiResponse<?> promoteBaseline(@PathVariable("id") Long id,
                                          @RequestParam(value = "configScope", required = false) String configScope) {
        requireAdmin();
        Long userId = PermissionHelper.getCurrentUserId();
        return ApiResponse.success(evalDomainService.promoteBaseline(id, configScope, userId), TraceIdHolder.getOrCreate());
    }

    /**
     * 与基线比较（report-only）。
     */
    @GetMapping("/tasks/{id}/compare-baseline")
    public ApiResponse<Map<String, Object>> compareBaseline(@PathVariable("id") Long id,
                                                            @RequestParam(value = "configScope", required = false) String configScope) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.compareToBaseline(id, configScope), TraceIdHolder.getOrCreate());
    }

    /**
     * 配置知识库评测质量门禁（默认 report-only）。
     */
    @PostMapping("/gates")
    public ApiResponse<?> configureGate(@RequestBody GateCommand command) {
        requireAdmin();
        if (command == null || command.getKbId() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId 不能为空");
        }
        Long userId = PermissionHelper.getCurrentUserId();
        return ApiResponse.success(evalDomainService.configureGate(
                command.getKbId(), command.getPolicyJson(),
                command.getReportOnly() == null || command.getReportOnly(), userId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识库评测质量门禁。
     */
    @GetMapping("/gates")
    public ApiResponse<?> getGate(@RequestParam("kbId") Long kbId) {
        requireAdmin();
        return ApiResponse.success(evalDomainService.getGate(kbId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询评测任务的门禁判定结果（能力 6，供 CI 调用）。
     *
     * <p>返回体里的 {@code blocking} 是给脚本的唯一判定字段：
     * {@code true} 表示门禁未通过、应阻断发布。任务未结束时恒为 {@code false}。</p>
     *
     * @param taskId 评测任务 ID
     */
    @GetMapping("/tasks/{taskId}/gate-verdict")
    public ApiResponse<?> getGateVerdict(@PathVariable("taskId") Long taskId) {
        requireAdmin();
        LOGGER.info("【评测】查询门禁判定 | taskId={}", taskId);
        return ApiResponse.success(
                evalDomainService.getGateVerdict(taskId), TraceIdHolder.getOrCreate());
    }

    public static class GateCommand {
        private Long kbId;
        private String policyJson;
        private Boolean reportOnly;
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getPolicyJson() { return policyJson; }
        public void setPolicyJson(String policyJson) { this.policyJson = policyJson; }
        public Boolean getReportOnly() { return reportOnly; }
        public void setReportOnly(Boolean reportOnly) { this.reportOnly = reportOnly; }
    }
}
