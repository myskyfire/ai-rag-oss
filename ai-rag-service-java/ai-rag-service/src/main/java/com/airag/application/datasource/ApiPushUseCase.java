package com.airag.application.datasource;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.identity.DocumentKeys;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.datasource.dto.ApiPushCommand;
import com.airag.domain.datasource.dto.ApiPushItemCommand;
import com.airag.domain.datasource.vo.ApiPushItemResultVO;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.domain.enums.SourceType;
import com.airag.domain.task.service.TaskConverter;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.SourceSyncSeqRepository;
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
 * 外部系统 API 推送用例（通用推送协议）。
 *
 * <p>外部业务系统通过 X-API-Key 鉴权后，将结构化知识条目直接推送到指定
 * api_push 类型数据源，由统一同步链路（SyncOrchestrator）完成入库与派生任务。
 * Python 侧 {@code run_sync()} 原生支持 {@code payload.items} 直接入库，
 * 本用例只负责协议校验、批次控制与任务编排。</p>
 *
 * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §10.3 外部系统同步设计</p>
 */
@Component
public class ApiPushUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiPushUseCase.class);

    /** 知识类型白名单。 */
    private static final Set<String> KNOWLEDGE_TYPE_WHITELIST =
        Set.of("document", "faq", "incident", "case", "ticket");

    /** 入库模式白名单。 */
    private static final Set<String> INGEST_MODE_WHITELIST =
        Set.of("fulltext", "summary", "index_only");

    /** 可见范围白名单。 */
    private static final Set<String> VISIBILITY_SCOPE_WHITELIST =
        Set.of("team", "kb", "public");

    /** extAttrs 键值约束。 */
    private static final int MAX_EXT_ATTR_KEYS = 16;
    private static final int MAX_EXT_ATTR_KEY_LEN = 64;
    private static final int MAX_EXT_ATTR_VALUE_LEN = 500;

    /** 单条 contentText 上限（1MB），防止任务 payload 膨胀。 */
    private static final int MAX_CONTENT_TEXT_LENGTH = 1024 * 1024;

    private final DataSourceRepository dataSourceRepository;
    private final TaskRepository taskRepository;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final SourceSyncSeqRepository sourceSyncSeqRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public ApiPushUseCase(DataSourceRepository dataSourceRepository, TaskRepository taskRepository,
                         SourceSyncRunRepository sourceSyncRunRepository,
                         SourceSyncSeqRepository sourceSyncSeqRepository,
                         KnowledgeBaseRepository knowledgeBaseRepository) {
        this.dataSourceRepository = dataSourceRepository;
        this.taskRepository = taskRepository;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.sourceSyncSeqRepository = sourceSyncSeqRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /**
     * 接收外部系统推送的一批知识条目，校验白名单后创建同步任务。
     *
     * @param sourceId api_push 类型数据源 ID
     * @param command  推送内容
     * @return 同步批次信息（含任务编码，可轮询状态）
     */
    @org.springframework.transaction.annotation.Transactional
    public SourceSyncRunVO push(Long sourceId, ApiPushCommand command) {
        DataSourceEntity source = dataSourceRepository.findById(sourceId);
        if (source == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "DataSource not found");
        }
        if (!"active".equals(source.getStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "DataSource is disabled");
        }
        if (!"api_push".equals(source.getSourceType())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE,
                "Only api_push data sources accept pushed items");
        }

        // Q2：批级幂等——相同 idempotencyKey 的重复推送直接返回首次受理结果，不重复建任务
        String idempotencyKey = trimToNull(command.getIdempotencyKey());
        if (idempotencyKey != null) {
            SourceSyncRunEntity existing = sourceSyncRunRepository.findByIdempotencyKey(sourceId, idempotencyKey);
            if (existing != null) {
                LOGGER.info("【API推送】幂等命中，跳过重复批次 | sourceId={} | idempotencyKey={} | runId={}",
                    sourceId, idempotencyKey, existing.getId());
                return toRunVO(existing, null, List.of());
            }
        }

        List<ApiPushItemResultVO> itemReferences = new ArrayList<>(command.getItems().size());
        // 归属权威来源：条目所属团队取自目标知识库，推送入参 teamId 仅用于一致性校验
        Long kbTeamId = resolveKbTeamId(source.getKbId());
        List<Map<String, Object>> normalizedItems =
            normalizeAndValidate(source, kbTeamId, command.getItems(), itemReferences);

        String traceId = TraceIdHolder.getOrCreate();
        LocalDateTime now = LocalDateTime.now();
        SourceSyncRunEntity run = new SourceSyncRunEntity();
        run.setRunCode(UUID.randomUUID().toString());
        run.setDataSourceId(sourceId);
        run.setKbId(source.getKbId());
        run.setTraceId(traceId);
        run.setIdempotencyKey(idempotencyKey);
        run.setSourceType(SourceType.API_PUSH.getCode());
        run.setSyncScope("incremental");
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
        payload.put("syncScope", "incremental");
        payload.put("force", false);
        payload.put("items", normalizedItems);
        TaskEntity task = taskRepository.createSyncTask(
            sourceId, SourceType.API_PUSH.getCode(), source.getKbId(), payload);
        sourceSyncRunRepository.bindTaskCode(run.getId(), task.getTaskCode());
        run.setTaskCode(task.getTaskCode());

        LOGGER.info("【API推送】已受理 | sourceId={} | kbId={} | itemCount={} | taskCode={}",
            sourceId, source.getKbId(), normalizedItems.size(), task.getTaskCode());
        return toRunVO(run, TaskConverter.toSummary(task), itemReferences);
    }

    /**
     * 按通用推送协议逐条白名单校验，并映射为 Python 同步链路的 item 格式。
     */
    private List<Map<String, Object>> normalizeAndValidate(DataSourceEntity source, Long kbTeamId,
                                                            List<ApiPushItemCommand> items,
                                                            List<ApiPushItemResultVO> itemReferences) {
        Set<String> seenRefs = new HashSet<>();
        List<Map<String, Object>> normalized = new ArrayList<>(items.size());
        for (ApiPushItemCommand item : items) {
            // 团队归属以目标知识库为准：若推送方显式传了 teamId 则必须与知识库一致，避免写入错误归属
            if (item.getTeamId() != null && kbTeamId != null && !kbTeamId.equals(item.getTeamId())) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "teamId " + item.getTeamId() + " does not match knowledge base team " + kbTeamId);
            }
            // 身份优先级：业务自带 sourceRef / docKey > 服务端代生成 docKey。
            // 两者都传且不一致时直接拒绝，避免业务方两套 ID 指向不同文档。
            String suppliedRef = DocumentKeys.normalize(item.getSourceRef());
            String suppliedKey = DocumentKeys.normalize(item.getDocKey());
            if (!suppliedRef.isEmpty() && !suppliedKey.isEmpty() && !suppliedRef.equals(suppliedKey)) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "sourceRef and docKey must match when both are provided");
            }
            String sourceRef = !suppliedRef.isEmpty() ? suppliedRef
                : (!suppliedKey.isEmpty() ? suppliedKey : DocumentKeys.generate(DocumentKeys.SCOPE_API_PUSH));
            if (!seenRefs.add(sourceRef)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Duplicate sourceRef in batch: " + sourceRef);
            }
            // Q2：单调序号校验——携带 syncSeq 时按 sourceRef 推进，旧序号/重复序号拒收。
            // advance 与本次推送处于同一事务，后续校验失败回滚时序号推进一并回滚。
            if (item.getSyncSeq() != null) {
                boolean advanced = sourceSyncSeqRepository.advance(source.getId(), sourceRef, item.getSyncSeq());
                if (!advanced) {
                    throw new BizException(ErrorCodes.CONFLICT,
                        "Stale or duplicate syncSeq for sourceRef: " + sourceRef
                            + ", seq=" + item.getSyncSeq());
                }
            }
            ApiPushItemResultVO reference = new ApiPushItemResultVO();
            reference.setSourceRef(sourceRef);
            reference.setDocKey(sourceRef);
            itemReferences.add(reference);

            String knowledgeType = orDefault(item.getKnowledgeType(), "document");
            requireWhitelist(knowledgeType, KNOWLEDGE_TYPE_WHITELIST, "knowledgeType");

            String ingestMode = orDefault(item.getIngestMode(), "fulltext");
            requireWhitelist(ingestMode, INGEST_MODE_WHITELIST, "ingestMode");

            String visibilityScope = orDefault(item.getVisibilityScope(), "team");
            requireWhitelist(visibilityScope, VISIBILITY_SCOPE_WHITELIST, "visibilityScope");

            String contentText = nz(item.getContentText());
            String summary = nz(item.getSummary());
            if (contentText.length() > MAX_CONTENT_TEXT_LENGTH) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "contentText exceeds 1MB limit for sourceRef: " + sourceRef);
            }
            // index_only 模式允许无正文（仅摘要入索引）；其余模式必须有正文
            if (contentText.isEmpty() && summary.isEmpty() && !"index_only".equals(ingestMode)) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "contentText or summary is required for sourceRef: " + sourceRef);
            }
            if ("faq".equals(knowledgeType)
                    && (nz(item.getQuestion()).isEmpty() || nz(item.getAnswer()).isEmpty())) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "question and answer are required for faq items: " + sourceRef);
            }

            String sourceUrl = nz(item.getSourceUrl());
            if (!sourceUrl.isEmpty() && !sourceUrl.startsWith("http://") && !sourceUrl.startsWith("https://")) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "sourceUrl must be http/https for sourceRef: " + sourceRef);
            }

            Map<String, Object> extAttrs = sanitizeExtAttrs(item.getExtAttrs(), sourceRef);

            Map<String, Object> record = new LinkedHashMap<>();
            record.put("kbId", source.getKbId());
            if (kbTeamId != null) {
                record.put("teamId", kbTeamId);
            }
            // 兼容 _normalize_sync_item（title）与 run_sync 输出（itemTitle）两种读取路径
            record.put("title", nz(item.getTitle()));
            record.put("itemTitle", nz(item.getTitle()));
            record.put("knowledgeType", knowledgeType);
            record.put("ingestMode", ingestMode);
            record.put("sourceType", SourceType.API_PUSH.getCode());
            record.put("sourceRef", sourceRef);
            record.put("docKey", sourceRef);
            record.put("sourceUrl", sourceUrl);
            record.put("externalVersion", nz(item.getExternalVersion()));
            record.put("summary", summary);
            // 兼容 contentText / rawText 两种读取路径
            record.put("contentText", contentText);
            record.put("rawText", contentText);
            record.put("question", nz(item.getQuestion()));
            record.put("answer", nz(item.getAnswer()));
            record.put("visibilityScope", visibilityScope);
            record.put("parseMode", "text");
            if (!extAttrs.isEmpty()) {
                record.put("extAttrs", extAttrs);
            }
            normalized.add(record);
        }
        return normalized;
    }

    /** 取目标知识库所属团队（条目团队归属的权威来源）。 */
    private Long resolveKbTeamId(Long kbId) {
        if (kbId == null) {
            return null;
        }
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        return kb == null ? null : kb.getTeamId();
    }

    /** extAttrs 白名单清洗：键数量/长度/值类型与长度约束，杜绝任意结构注入。 */
    private Map<String, Object> sanitizeExtAttrs(Map<String, Object> extAttrs, String sourceRef) {
        if (extAttrs == null || extAttrs.isEmpty()) {
            return Map.of();
        }
        if (extAttrs.size() > MAX_EXT_ATTR_KEYS) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                "extAttrs must not exceed " + MAX_EXT_ATTR_KEYS + " keys for sourceRef: " + sourceRef);
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : extAttrs.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank() || key.length() > MAX_EXT_ATTR_KEY_LEN) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "extAttrs key invalid for sourceRef: " + sourceRef);
            }
            Object value = entry.getValue();
            if (value == null) {
                continue;
            }
            if (value instanceof Number || value instanceof Boolean) {
                sanitized.put(key, value);
            } else if (value instanceof String s) {
                if (s.length() > MAX_EXT_ATTR_VALUE_LEN) {
                    throw new BizException(ErrorCodes.BAD_REQUEST,
                        "extAttrs value exceeds " + MAX_EXT_ATTR_VALUE_LEN + " chars for sourceRef: " + sourceRef);
                }
                sanitized.put(key, s);
            } else {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "extAttrs only accepts string/number/boolean values for sourceRef: " + sourceRef);
            }
        }
        return sanitized;
    }

    private static void requireWhitelist(String value, Set<String> whitelist, String fieldName) {
        if (!whitelist.contains(value)) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                fieldName + " not in whitelist: " + value);
        }
    }

    private static String orDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static SourceSyncRunVO toRunVO(SourceSyncRunEntity entity, com.airag.domain.task.vo.TaskSummaryVO task,
                                           List<ApiPushItemResultVO> itemReferences) {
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
        vo.setSyncedCount(entity.getSyncedCount());
        vo.setFollowupTaskCount(entity.getFollowupTaskCount());
        vo.setAcceptedAt(entity.getAcceptedAt());
        vo.setTask(task);
        vo.setItems(itemReferences);
        return vo;
    }
}
