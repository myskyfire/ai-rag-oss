package com.airag.application.datasource;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.datasource.dto.CreateDataSourceCommand;
import com.airag.domain.datasource.dto.UpdateDataSourceCommand;
import com.airag.domain.datasource.vo.DataSourceVO;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.domain.enums.SourceType;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.task.service.TaskConverter;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 数据源应用用例。Repository 返回 Entity，UseCase 做 Entity→VO 映射。
 */
@Component
public class DataSourceUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataSourceUseCase.class);

    private final DataSourceRepository dataSourceRepository;
    private final TaskRepository taskRepository;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final KnowledgeItemDomainService knowledgeItemDomainService;
    private final DataSourceConfigCodec configCodec;
    private final ConnectorRegistry connectorRegistry;

    public DataSourceUseCase(DataSourceRepository dataSourceRepository, TaskRepository taskRepository,
                             SourceSyncRunRepository sourceSyncRunRepository,
                             KnowledgeItemDomainService knowledgeItemDomainService) {
        this(dataSourceRepository, taskRepository, sourceSyncRunRepository, knowledgeItemDomainService,
            builtinCodec(), builtinRegistry());
    }

    private static ConnectorRegistry builtinRegistry() {
        return new ConnectorRegistry(java.util.List.of(
            new com.airag.application.datasource.builtin.FeishuConnectorDescriptor(),
            new com.airag.application.datasource.builtin.ConfluenceConnectorDescriptor(),
            new com.airag.application.datasource.builtin.UrlImportConnectorDescriptor(),
            new com.airag.application.datasource.builtin.ApiPushConnectorDescriptor()));
    }

    private static DataSourceConfigCodec builtinCodec() {
        return new DataSourceConfigCodec(builtinRegistry());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DataSourceUseCase(DataSourceRepository dataSourceRepository, TaskRepository taskRepository,
                             SourceSyncRunRepository sourceSyncRunRepository,
                             KnowledgeItemDomainService knowledgeItemDomainService,
                             DataSourceConfigCodec configCodec, ConnectorRegistry connectorRegistry) {
        this.dataSourceRepository = dataSourceRepository;
        this.taskRepository = taskRepository;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.knowledgeItemDomainService = knowledgeItemDomainService;
        this.configCodec = configCodec;
        this.connectorRegistry = connectorRegistry;
    }

    public List<DataSourceVO> list(Long kbId) {
        List<DataSourceEntity> entities = dataSourceRepository.findByKbId(kbId);
        List<DataSourceVO> result = new ArrayList<>(entities.size());
        for (DataSourceEntity e : entities) {
            result.add(toVO(e));
        }
        return result;
    }

    public DataSourceVO get(Long id) {
        DataSourceEntity entity = dataSourceRepository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        return toVO(entity);
    }

    public DataSourceVO create(CreateDataSourceCommand command) {
        String sourceType = command.getSourceType();
        // 开放化：优先用 connector registry 校验；未注册的自定义类型回退到既有枚举校验。
        if (!connectorRegistry.contains(sourceType)) {
            try {
                com.airag.domain.enums.SourceType.fromCode(sourceType);
            } catch (IllegalArgumentException ex) {
                throw new BizException(ErrorCodes.UNPROCESSABLE, "Unsupported data source type: " + sourceType);
            }
        }
        DataSourceEntity entity = new DataSourceEntity();
        entity.setKbId(command.getKbId());
        try {
            entity.setSourceType(sourceType);
        } catch (IllegalArgumentException ex) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "Unsupported data source type: " + sourceType);
        }
        entity.setSourceName(command.getSourceName());
        entity.setConfigJson(configCodec.createConfig(sourceType, command.getConfigJson(),
            command.getDocId(), command.getDocUrl(), command.getAppId(), command.getAppSecret()));
        applySyncPolicy(entity, command.getSyncMode(), command.getRefreshIntervalSec());
        entity.setStatus("active");
        DataSourceEntity saved = dataSourceRepository.save(entity);
        return toVO(saved);
    }

    public DataSourceVO update(Long id, UpdateDataSourceCommand command) {
        DataSourceEntity existing = dataSourceRepository.findById(id);
        if (existing == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        if (command.getSourceName() != null) {
            existing.setSourceName(command.getSourceName());
        }
        existing.setConfigJson(configCodec.updateConfig(
            existing.getSourceType() != null ? existing.getSourceType() : "",
            existing.getConfigJson(), command.getConfigJson(), command.getDocId(), command.getDocUrl(),
            command.getAppId(), command.getAppSecret()));
        if (command.getSyncMode() != null || command.getRefreshIntervalSec() != null) {
            String effectiveMode = command.getSyncMode();
            if (effectiveMode == null && command.getRefreshIntervalSec() != null
                && command.getRefreshIntervalSec() > 0 && "manual".equals(existing.getSyncMode())) {
                effectiveMode = "schedule";
            }
            applySyncPolicy(existing,
                effectiveMode != null ? effectiveMode : existing.getSyncMode(),
                command.getRefreshIntervalSec() != null
                    ? command.getRefreshIntervalSec() : existing.getRefreshIntervalSec());
        }
        if (command.getStatus() != null) {
            existing.setStatus(command.getStatus());
        }
        DataSourceEntity updated = dataSourceRepository.update(id, existing);
        return toVO(updated);
    }

    public void delete(Long id) {
        DataSourceEntity entity = dataSourceRepository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        dataSourceRepository.softDelete(id);
    }

    @org.springframework.transaction.annotation.Transactional
    public SourceSyncRunVO triggerSync(Long sourceId, String syncScope, Boolean force) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        if (!"active".equals(source.getStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "DataSource is disabled");
        }
        String scope = (syncScope != null && !syncScope.isEmpty()) ? syncScope : "incremental";
        if (!"full".equals(scope) && !"incremental".equals(scope)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Unsupported sync scope");
        }
        String sourceType = source.getSourceType() != null ? source.getSourceType() : "manual";
        configCodec.validateSyncable(sourceType, source.getConfigJson());
        String traceId = TraceIdHolder.getOrCreate();
        LocalDateTime now = LocalDateTime.now();
        SourceSyncRunEntity run = new SourceSyncRunEntity();
        run.setRunCode(UUID.randomUUID().toString());
        run.setDataSourceId(sourceId);
        run.setKbId(source.getKbId());
        run.setTraceId(traceId);
        run.setSourceType(sourceType);
        run.setSyncScope(scope);
        run.setForce(Boolean.TRUE.equals(force));
        run.setStatus("accepted");
        run.setSyncedCount(0);
        run.setFollowupTaskCount(0);
        run.setAcceptedAt(now);
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        sourceSyncRunRepository.insert(run);
        dataSourceRepository.updateLastSyncAt(sourceId, now);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceSyncRunId", run.getId());
        payload.put("sourceSyncRunCode", run.getRunCode());
        payload.put("traceId", traceId);
        payload.put("syncScope", scope);
        payload.put("force", Boolean.TRUE.equals(force));
        payload.put("sourceConfig", configCodec.toExecutionConfig(sourceType, source.getConfigJson()));
        TaskEntity task = taskRepository.createSyncTask(sourceId, sourceType, source.getKbId(), payload);
        sourceSyncRunRepository.bindTaskCode(run.getId(), task.getTaskCode());
        run.setTaskCode(task.getTaskCode());
        return toRunVO(run, TaskConverter.toSummary(task));
    }

    /**
     * 触发一次「仅 ACL 周期重拉」。
     *
     * <p>复用现有 SYNC 任务通道与 SourceSyncRun 记录，payload 置 {@code aclOnly=true}；
     * Python 编排器只刷新文档级 ACL 快照，不拉取正文、不派生入库/重建跟进任务。
     * 调度器侧已做进行中/重复判定，本方法不做 source 级幂等去重。</p>
     *
     * @param sourceId 数据源 ID
     */
    @org.springframework.transaction.annotation.Transactional
    public void triggerAclRefresh(Long sourceId) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        if (!"active".equals(source.getStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "DataSource is disabled");
        }
        String sourceType = source.getSourceType() != null ? source.getSourceType() : "manual";
        configCodec.validateSyncable(sourceType, source.getConfigJson());
        String traceId = TraceIdHolder.getOrCreate();
        LocalDateTime now = LocalDateTime.now();
        SourceSyncRunEntity run = new SourceSyncRunEntity();
        run.setRunCode(UUID.randomUUID().toString());
        run.setDataSourceId(sourceId);
        run.setKbId(source.getKbId());
        run.setTraceId(traceId);
        run.setSourceType(sourceType);
        run.setSyncScope("full");
        run.setForce(false);
        run.setStatus("accepted");
        run.setSyncedCount(0);
        run.setFollowupTaskCount(0);
        run.setAcceptedAt(now);
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        sourceSyncRunRepository.insert(run);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sourceSyncRunId", run.getId());
        payload.put("sourceSyncRunCode", run.getRunCode());
        payload.put("traceId", traceId);
        payload.put("syncScope", "full");
        payload.put("force", false);
        payload.put("aclOnly", Boolean.TRUE);
        payload.put("operation", "acl_refresh");
        payload.put("sourceConfig", configCodec.toExecutionConfig(sourceType, source.getConfigJson()));
        TaskEntity task = taskRepository.createSyncTask(sourceId, sourceType, source.getKbId(), payload);
        sourceSyncRunRepository.bindTaskCode(run.getId(), task.getTaskCode());
        LOGGER.info("ACL 周期重拉已受理: sourceId={}, sourceType={}, runCode={}, taskCode={}",
            sourceId, sourceType, run.getRunCode(), task.getTaskCode());
    }

    public SourceSyncRunVO getSyncRun(Long sourceId, Long runId) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        SourceSyncRunEntity run = sourceSyncRunRepository.findByIdAndDataSourceId(runId, sourceId);
        if (run == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Source sync run not found");
        }
        TaskEntity taskEntity = run.getTaskCode() == null ? null : taskRepository.findByCode(run.getTaskCode());
        TaskSummaryVO task = taskEntity == null ? null : TaskConverter.toSummary(taskEntity);
        return toRunVO(run, task);
    }

    /**
     * 仅允许对失败批次重试，并通过统一同步触发流程创建新的批次。
     */
    @org.springframework.transaction.annotation.Transactional
    public SourceSyncRunVO retrySyncRun(Long sourceId, Long runId) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        SourceSyncRunEntity failedRun = sourceSyncRunRepository.findByIdAndDataSourceId(runId, sourceId);
        if (failedRun == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Source sync run not found");
        }
        if (!"failed".equals(failedRun.getStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "Only failed source sync runs can be retried");
        }
        return triggerSync(sourceId, failedRun.getSyncScope(), failedRun.getForce());
    }

    public PageVO<SourceSyncRunVO> listSyncRuns(Long sourceId, Integer pageNo, Integer pageSize) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        int effectivePageNo = pageNo != null && pageNo > 0 ? pageNo : 1;
        int effectivePageSize = pageSize != null && pageSize > 0 ? Math.min(pageSize, 100) : 20;
        Page<SourceSyncRunEntity> page = sourceSyncRunRepository.selectPage(sourceId, effectivePageNo, effectivePageSize);
        List<SourceSyncRunVO> result = new ArrayList<>();
        for (SourceSyncRunEntity entity : page.getRecords()) {
            result.add(toRunVO(entity, null));
        }
        return PageVO.of(effectivePageNo, effectivePageSize, page.getTotal(), result);
    }

    public List<TaskSummaryVO> listSyncTasks(Long sourceId) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        List<TaskEntity> entities = taskRepository.findSyncTasksBySourceId(sourceId);
        List<TaskSummaryVO> result = new ArrayList<>(entities.size());
        for (TaskEntity e : entities) {
            result.add(TaskConverter.toSummary(e));
        }
        return result;
    }

    /**
     * 外部数据源同步后补偿：对比 DB 中已有的 items 与外部数据源当前返回的 sourceRefs，
     * 将 DB 中存在但外部已删除的 items 软删除。
     *
     * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §6.6</p>
     *
     * @param sourceId    数据源 ID
     * @param currentRefs 外部系统当前返回的 sourceRef 集合（如飞书 docToken 列表）
     * @return 被软删除的 itemId 列表
     */
    public List<Long> reconcileAfterSync(Long sourceId, Set<String> currentRefs) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        String sourceType = source.getSourceType();
        if (sourceType == null) {
            LOGGER.warn("DataSource sourceId={} has null sourceType, skip reconcile", sourceId);
            return new ArrayList<>();
        }
        return knowledgeItemDomainService.reconcileExternalItems(
            source.getKbId(), sourceType, currentRefs);
    }

    /** 定时同步间隔下限 60 秒、上限 30 天，防止误配过密导致上游限流。 */
    public static final int MIN_REFRESH_INTERVAL_SEC = 60;
    public static final int MAX_REFRESH_INTERVAL_SEC = 30 * 24 * 3600;

    private static void applySyncPolicy(DataSourceEntity entity, String syncMode, Integer refreshIntervalSec) {
        String mode = syncMode;
        Integer interval = refreshIntervalSec;
        if (mode == null) {
            mode = (interval != null && interval > 0) ? "schedule" : "manual";
        }
        if (!"manual".equals(mode) && !"schedule".equals(mode)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Unsupported sync mode: " + mode);
        }
        if ("schedule".equals(mode)) {
            if (interval == null || interval < MIN_REFRESH_INTERVAL_SEC || interval > MAX_REFRESH_INTERVAL_SEC) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "refreshIntervalSec must be between " + MIN_REFRESH_INTERVAL_SEC
                        + " and " + MAX_REFRESH_INTERVAL_SEC);
            }
        } else {
            interval = null;
        }
        entity.setSyncMode(mode);
        entity.setRefreshIntervalSec(interval);
    }

    private static SourceSyncRunVO toRunVO(SourceSyncRunEntity entity, TaskSummaryVO task) {
        SourceSyncRunVO vo = new SourceSyncRunVO();
        vo.setId(entity.getId());
        vo.setRunCode(entity.getRunCode());
        vo.setStatus(entity.getStatus());
        vo.setPhase(entity.getPhase());
        vo.setProgressPercent(entity.getProgressPercent());
        vo.setTraceId(entity.getTraceId());
        vo.setSourceType(entity.getSourceType());
        vo.setSyncScope(entity.getSyncScope());
        vo.setForce(entity.getForce());
        vo.setTotalItems(entity.getTotalItems());
        vo.setSyncedCount(entity.getSyncedCount());
        vo.setCreatedCount(entity.getCreatedCount());
        vo.setUpdatedCount(entity.getUpdatedCount());
        vo.setUnchangedCount(entity.getUnchangedCount());
        vo.setDeletedCount(entity.getDeletedCount());
        vo.setFailedCount(entity.getFailedCount());
        vo.setFollowupTaskCount(entity.getFollowupTaskCount());
        vo.setErrorCode(entity.getErrorCode());
        vo.setErrorSummary(entity.getErrorSummary());
        vo.setResultSummaryJson(entity.getResultSummaryJson());
        vo.setAcceptedAt(entity.getAcceptedAt());
        vo.setStartedAt(entity.getStartedAt());
        vo.setFinishedAt(entity.getFinishedAt());
        vo.setTask(task);
        return vo;
    }

    private DataSourceVO toVO(DataSourceEntity entity) {
        DataSourceVO vo = new DataSourceVO();
        vo.setId(entity.getId());
        vo.setKbId(entity.getKbId());
        vo.setSourceType(entity.getSourceType());
        vo.setSourceName(entity.getSourceName());
        vo.setConfigJson(configCodec.toPublicConfig(
            entity.getSourceType(),
            entity.getConfigJson()));
        vo.setSyncMode(entity.getSyncMode());
        vo.setRefreshIntervalSec(entity.getRefreshIntervalSec());
        vo.setStatus(entity.getStatus());
        vo.setLastSyncAt(entity.getLastSyncAt());
        return vo;
    }
}
