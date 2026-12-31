package com.airag.controller;

import com.airag.application.datasource.ConnectorRegistry;
import com.airag.application.datasource.DataSourceUseCase;
import com.airag.application.datasource.SourceSyncPreviewUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.CreateDataSourceRequest;
import com.airag.controller.request.UpdateDataSourceRequest;
import com.airag.domain.datasource.dto.CreateDataSourceCommand;
import com.airag.domain.datasource.dto.UpdateDataSourceCommand;
import com.airag.domain.datasource.vo.DataSourceVO;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部数据源（飞书/Jira）管理接口。
 * <p>一期：支持数据源增删改查配置管理、同步触发及同步任务查询。</p>
 *
 * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md}、{@code RAG接口设计文档（HTTP-MCP）.md} §5.4</p>
 *
 * @author Copilot
 * @since 2026-06-24
 */
@RestController
@RequestMapping("/rag/data-sources")
public class DataSourceController {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataSourceController.class);

    private final DataSourceUseCase dataSourceUseCase;
    private final SourceSyncPreviewUseCase sourceSyncPreviewUseCase;
    private final ConnectorRegistry connectorRegistry;

    public DataSourceController(DataSourceUseCase dataSourceUseCase, SourceSyncPreviewUseCase sourceSyncPreviewUseCase) {
        this(dataSourceUseCase, sourceSyncPreviewUseCase, new ConnectorRegistry(java.util.List.of(
            new com.airag.application.datasource.builtin.FeishuConnectorDescriptor(),
            new com.airag.application.datasource.builtin.ConfluenceConnectorDescriptor(),
            new com.airag.application.datasource.builtin.UrlImportConnectorDescriptor(),
            new com.airag.application.datasource.builtin.ApiPushConnectorDescriptor())));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DataSourceController(DataSourceUseCase dataSourceUseCase, SourceSyncPreviewUseCase sourceSyncPreviewUseCase,
                                ConnectorRegistry connectorRegistry) {
        this.dataSourceUseCase = dataSourceUseCase;
        this.sourceSyncPreviewUseCase = sourceSyncPreviewUseCase;
        this.connectorRegistry = connectorRegistry;
    }

    /**
     * 管理端：数据源连接器类型下拉 + 配置表单 Schema。
     *
     * <p>前端据此动态渲染"新建数据源"表单，新连接器只需注册 descriptor，前端零改动。
     * 与执行面（Python）用同一个 type 字符串对齐。</p>
     */
    @GetMapping("/connectors")
    public ApiResponse<List<ConnectorRegistry.ConnectorTypeInfo>> listConnectors() {
        return ApiResponse.success(connectorRegistry.listTypes(), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询数据源列表。
     *
     * @param kbId 知识库 ID（可选）
     * @return 数据源列表
     */
    @GetMapping
    public ApiResponse<List<DataSourceVO>> list(
        @RequestParam(value = "kbId", required = false) Long kbId
    ) {
        return ApiResponse.success(dataSourceUseCase.list(kbId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询数据源详情。
     *
     * @param sourceId 数据源 ID
     * @return 数据源详情
     */
    @GetMapping("/{sourceId}")
    public ApiResponse<DataSourceVO> get(@PathVariable("sourceId") Long sourceId) {
        return ApiResponse.success(dataSourceUseCase.get(sourceId), TraceIdHolder.getOrCreate());
    }

    /**
     * 新增数据源。
     *
     * @param request 创建请求
     * @return 新增的数据源
     */
    @PostMapping
    public ApiResponse<DataSourceVO> create(@Valid @RequestBody CreateDataSourceRequest request) {
        LOGGER.info("【数据源】创建数据源 | sourceName={} | sourceType={} | kbId={} | syncMode={}",
                request.getSourceName(), request.getSourceType(), request.getKbId(), request.getSyncMode());
        CreateDataSourceCommand command = new CreateDataSourceCommand();
        command.setSourceName(request.getSourceName());
        command.setSourceType(request.getSourceType());
        command.setKbId(request.getKbId());
        command.setSyncMode(request.getSyncMode());
        command.setRefreshIntervalSec(request.getRefreshIntervalSec());
        command.setConfigJson(request.getConfigJson());
        command.setDocId(request.getDocId());
        command.setDocUrl(request.getDocUrl());
        command.setAppId(request.getAppId());
        command.setAppSecret(request.getAppSecret());
        return ApiResponse.success(dataSourceUseCase.create(command), TraceIdHolder.getOrCreate());
    }

    /**
     * 更新数据源。
     *
     * @param sourceId 数据源 ID
     * @param request  更新请求
     * @return 更新后的数据源
     */
    @PutMapping("/{sourceId}")
    public ApiResponse<DataSourceVO> update(
        @PathVariable("sourceId") Long sourceId,
        @RequestBody UpdateDataSourceRequest request
    ) {
        UpdateDataSourceCommand command = new UpdateDataSourceCommand();
        command.setSourceName(request.getSourceName());
        command.setSyncMode(request.getSyncMode());
        command.setRefreshIntervalSec(request.getRefreshIntervalSec());
        command.setConfigJson(request.getConfigJson());
        command.setStatus(request.getStatus());
        command.setDocId(request.getDocId());
        command.setDocUrl(request.getDocUrl());
        command.setAppId(request.getAppId());
        command.setAppSecret(request.getAppSecret());
        return ApiResponse.success(dataSourceUseCase.update(sourceId, command), TraceIdHolder.getOrCreate());
    }

    /**
     * 删除数据源（软删除）。
     *
     * @param sourceId 数据源 ID
     * @return 操作结果
     */
    @DeleteMapping("/{sourceId}")
    public ApiResponse<Void> delete(@PathVariable("sourceId") Long sourceId) {
        LOGGER.info("【数据源】删除数据源 | sourceId={}", sourceId);
        dataSourceUseCase.delete(sourceId);
        LOGGER.info("【数据源】数据源已删除 | sourceId={}", sourceId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 触发数据源同步（G-3）。
     * <p>接口语义：受理成功，异步触发同步任务；返回任务受理结果而非同步完成结果。</p>
     *
     * @param sourceId 数据源 ID
     * @param request  触发参数（syncScope/operatorId/force）
     * @return 受理后的任务摘要
     */
    @PostMapping("/{sourceId}/sync")
    public ApiResponse<SourceSyncRunVO> triggerSync(
        @PathVariable("sourceId") Long sourceId,
        @RequestBody(required = false) SyncTriggerRequest request
    ) {
        SyncTriggerRequest req = request != null ? request : new SyncTriggerRequest();
        return ApiResponse.success(
            dataSourceUseCase.triggerSync(sourceId, req.getSyncScope(), req.getForce()),
            TraceIdHolder.getOrCreate()
        );
    }

    /**
     * 查询数据源同步批次（业务受理与终态视图；不替代底层任务排障列表）。
     */
    @GetMapping("/{sourceId}/sync-runs")
    public ApiResponse<PageVO<SourceSyncRunVO>> listSyncRuns(
        @PathVariable("sourceId") Long sourceId,
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        return ApiResponse.success(dataSourceUseCase.listSyncRuns(sourceId, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询一个同步批次详情，包含脱敏后的关联任务摘要。
     */
    @GetMapping("/{sourceId}/sync-runs/{runId}")
    public ApiResponse<SourceSyncRunVO> getSyncRun(
        @PathVariable("sourceId") Long sourceId,
        @PathVariable("runId") Long runId
    ) {
        return ApiResponse.success(dataSourceUseCase.getSyncRun(sourceId, runId), TraceIdHolder.getOrCreate());
    }

    /**
     * 重试失败的数据源同步批次；会创建新的同步批次，不修改原批次。
     */
    @PostMapping("/{sourceId}/sync-runs/{runId}/retry")
    public ApiResponse<SourceSyncRunVO> retrySyncRun(
        @PathVariable("sourceId") Long sourceId,
        @PathVariable("runId") Long runId
    ) {
        LOGGER.info("【数据源】重试失败同步批次 | sourceId={} | runId={}", sourceId, runId);
        return ApiResponse.success(dataSourceUseCase.retrySyncRun(sourceId, runId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询数据源下的同步任务列表（G-4）。
     *
     * @param sourceId 数据源 ID
     * @return 同步任务列表
     */
    @GetMapping("/{sourceId}/sync-tasks")
    public ApiResponse<List<TaskSummaryVO>> listSyncTasks(
        @PathVariable("sourceId") Long sourceId
    ) {
        return ApiResponse.success(dataSourceUseCase.listSyncTasks(sourceId), TraceIdHolder.getOrCreate());
    }

    /**
     * 浏览器不能提交 source inventory：完整性无法由控制面证明。
     * Worker 内部 inventory 回调将在服务间签名链路接入后再启用 preview 生成。
     */
    @PostMapping("/{sourceId}/sync-preview")
    public ApiResponse<Void> syncPreview(@PathVariable Long sourceId) {
        throw new BizException(ErrorCodes.UNPROCESSABLE,
            "Browser inventory preview is disabled; only authenticated worker inventory may create a deletion proposal");
    }
    @GetMapping("/{sourceId}/sync-previews/{previewId}") public ApiResponse<?> getSyncPreview(@PathVariable Long sourceId,@PathVariable Long previewId){return ApiResponse.success(sourceSyncPreviewUseCase.get(sourceId,previewId),TraceIdHolder.getOrCreate());}
    @PostMapping("/{sourceId}/sync-previews/{previewId}/approve-deletions") public ApiResponse<?> approveDeletions(@PathVariable Long sourceId,@PathVariable Long previewId,@RequestBody ApprovalRequest request){if(!com.airag.framework.auth.service.PermissionHelper.isTeamAdmin())throw new BizException(ErrorCodes.FORBIDDEN,"仅管理员可审批删除");return ApiResponse.success(java.util.Map.of("submitted",sourceSyncPreviewUseCase.approve(sourceId,previewId,request.getChecksum(),request.getConfirmation(),com.airag.framework.auth.service.PermissionHelper.getCurrentUserId())),TraceIdHolder.getOrCreate());}

    public static class SyncPreviewRequest {private List<String> currentRefs;private Boolean inventoryComplete;public List<String> getCurrentRefs(){return currentRefs;}public void setCurrentRefs(List<String> v){currentRefs=v;}public Boolean getInventoryComplete(){return inventoryComplete;}public void setInventoryComplete(Boolean v){inventoryComplete=v;}}
    public static class ApprovalRequest {private String checksum,confirmation;public String getChecksum(){return checksum;}public void setChecksum(String v){checksum=v;}public String getConfirmation(){return confirmation;}public void setConfirmation(String v){confirmation=v;}}

    /**
     * 旧版浏览器 reconcile 入口已禁用。
     *
     * <p>浏览器提交的 currentRefs 无法证明外部目录枚举是否完整，直接据此软删除会形成
     * 高风险误删。后续仅允许经认证的 worker inventory 生成变更预览，并通过
     * preview → approval → cleanup 的受控流程处理删除候选。</p>
     */
    @PostMapping("/{sourceId}/reconcile")
    public ApiResponse<Void> reconcile(@PathVariable("sourceId") Long sourceId) {
        throw new BizException(ErrorCodes.UNPROCESSABLE,
            "Direct reconcile is disabled; create an authenticated sync preview and approve deletion candidates instead");
    }

    /**
     * 同步触发请求体（内部 DTO，避免 Map）。
     */
    public static class SyncTriggerRequest {

        /** 同步范围：full / incremental */
        private String syncScope;
        /** 操作人 ID */
        private Long operatorId;
        /** 是否强制同步 */
        private Boolean force;

        public String getSyncScope() {
            return syncScope;
        }

        public void setSyncScope(String syncScope) {
            this.syncScope = syncScope;
        }

        public Long getOperatorId() {
            return operatorId;
        }

        public void setOperatorId(Long operatorId) {
            this.operatorId = operatorId;
        }

        public Boolean getForce() {
            return force;
        }

        public void setForce(Boolean force) {
            this.force = force;
        }
    }

    /**
     * 外部删除补偿请求体（§6.6）。
     */
    public static class ReconcileRequest {

        /** 外部系统当前返回的 sourceRef 列表（如飞书 docToken 列表） */
        private List<String> currentRefs;

        public List<String> getCurrentRefs() {
            return currentRefs;
        }

        public void setCurrentRefs(List<String> currentRefs) {
            this.currentRefs = currentRefs;
        }
    }
}
