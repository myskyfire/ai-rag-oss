package com.airag.application.relationship;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import com.airag.infrastructure.entity.RelationshipSyncHistoryEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.infrastructure.repository.RelationshipSourceRepository;
import com.airag.infrastructure.repository.RelationshipSyncHistoryRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 声明式关系来源登记与同步历史。
 *
 * <p>关系同步仍在请求内同步执行；本用例只保留受控来源快照和结果摘要，绝不伪装为 {@code kb_task}。
 * 保存的快照会移除未知顶层字段，且不包含 token、凭据、正文或 Cypher。</p>
 */
@Component
public class RelationshipSourceUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(RelationshipSourceUseCase.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final RelationshipSourceRepository relationshipSourceRepository;
    private final RelationshipSyncHistoryRepository relationshipSyncHistoryRepository;
    private final PythonServiceGateway pythonServiceGateway;
    private final ObjectMapper objectMapper;

    public RelationshipSourceUseCase(
            RelationshipSourceRepository relationshipSourceRepository,
            RelationshipSyncHistoryRepository relationshipSyncHistoryRepository,
            PythonServiceGateway pythonServiceGateway) {
        this.relationshipSourceRepository = relationshipSourceRepository;
        this.relationshipSyncHistoryRepository = relationshipSyncHistoryRepository;
        this.pythonServiceGateway = pythonServiceGateway;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 写入来源登记和一条同步结果。持久化异常不改变既有同步 HTTP 结果。
     */
    public void record(Long kbId, Map<String, Object> manifest, Map<String, Object> report) {
        record(kbId, manifest, report, RelationshipSyncRunContext.create(TraceIdHolder.getOrCreate()));
    }

    public void record(Long kbId, Map<String, Object> manifest, Map<String, Object> report,
                       RelationshipSyncRunContext runContext) {
        try {
            Map<String, Object> sanitizedManifest = sanitizeManifest(manifest);
            String sourceNamespace = stringValue(sanitizedManifest.get("sourceNamespace"));
            String sourceRef = stringValue(sanitizedManifest.get("sourceRef"));
            String version = stringValue(sanitizedManifest.get("version"));
            RelationshipSourceEntity source = relationshipSourceRepository.findByScope(kbId, sourceNamespace, sourceRef);
            LocalDateTime now = LocalDateTime.now();
            if (source == null) {
                source = new RelationshipSourceEntity();
                source.setKbId(kbId);
                source.setSourceNamespace(sourceNamespace);
                source.setSourceRef(sourceRef);
                source.setCreatedAt(now);
            }
            source.setVersion(version);
            source.setManifestJson(objectMapper.writeValueAsString(sanitizedManifest));
            boolean accepted = Boolean.TRUE.equals(report.get("accepted"));
            source.setStatus(accepted ? "success" : "failed");
            if (accepted) {
                source.setLastSyncedAt(now);
            }
            source.setUpdatedAt(now);
            if (source.getId() == null) {
                relationshipSourceRepository.insert(source);
            } else {
                relationshipSourceRepository.update(source);
            }
            writeHistory(source, kbId, sourceNamespace, sourceRef, version, report, runContext, now);
        } catch (Exception e) {
            LOGGER.warn("【声明关系】保存来源同步历史失败 | kbId={} | error={}", kbId, e.getClass().getSimpleName());
        }
    }

    public Map<String, Object> rerun(Long kbId, Long sourceId, boolean dryRun) {
        RelationshipSourceEntity source = relationshipSourceRepository.findById(sourceId);
        if (source == null || !kbId.equals(source.getKbId())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Relationship source not found");
        }
        Map<String, Object> manifest;
        try {
            manifest = objectMapper.readValue(source.getManifestJson(), Map.class);
        } catch (Exception e) {
            LOGGER.warn("【声明关系】读取来源快照失败 | kbId={} | sourceId={}", kbId, sourceId);
            throw new BizException(ErrorCodes.BAD_REQUEST, "Relationship source snapshot is unavailable");
        }
        if (dryRun) {
            return pythonServiceGateway.syncRelationshipSource(manifest, true);
        }
        RelationshipSyncRunContext runContext = RelationshipSyncRunContext.create(TraceIdHolder.getOrCreate());
        Map<String, Object> report = pythonServiceGateway.syncRelationshipSource(manifest, false, runContext);
        record(kbId, manifest, report, runContext);
        return withRunMetadata(report, runContext);
    }

    public Map<String, Object> list(Long kbId, String sourceNamespace, Integer pageNo, Integer pageSize) {
        int effectivePageNo = pageNo != null && pageNo > 0 ? pageNo : 1;
        int effectivePageSize = pageSize != null && pageSize > 0 ? Math.min(pageSize, MAX_PAGE_SIZE) : 20;
        List<Map<String, Object>> sources = new ArrayList<>();
        for (RelationshipSourceEntity source : relationshipSourceRepository.findByKbId(kbId, sourceNamespace)) {
            sources.add(toSourceView(source));
        }
        Page<RelationshipSyncHistoryEntity> page = relationshipSyncHistoryRepository.selectPage(
                kbId, sourceNamespace, effectivePageNo, effectivePageSize);
        List<Map<String, Object>> history = new ArrayList<>();
        for (RelationshipSyncHistoryEntity entry : page.getRecords()) {
            history.add(toHistoryView(entry));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sources", sources);
        result.put("history", PageVO.of(effectivePageNo, effectivePageSize, page.getTotal(), history));
        return result;
    }

    private void writeHistory(RelationshipSourceEntity source, Long kbId, String sourceNamespace,
                              String sourceRef, String version, Map<String, Object> report,
                              RelationshipSyncRunContext runContext, LocalDateTime now) {
        RelationshipSyncHistoryEntity history = new RelationshipSyncHistoryEntity();
        history.setSourceId(source.getId());
        history.setKbId(kbId);
        history.setSourceNamespace(sourceNamespace);
        history.setSourceRef(sourceRef);
        history.setVersion(version);
        if (runContext != null) {
            history.setRunId(runContext.getRunId());
            history.setTraceId(runContext.getTraceId());
        }
        history.setOperationStatus(Boolean.TRUE.equals(report.get("accepted")) ? "success" : "failed");
        history.setEntityCount(integerValue(report.get("entity_count")));
        history.setRelationCount(integerValue(report.get("relation_count")));
        history.setAnchoredEntities(integerValue(report.get("anchored_entities")));
        history.setUnanchoredEntities(integerValue(report.get("unanchored_entities")));
        history.setDeletedRelations(integerValue(report.get("deleted_relations")));
        history.setDeletedEntities(integerValue(report.get("deleted_entities")));
        history.setErrorSummary(errorSummary(report.get("errors")));
        history.setCreatedAt(now);
        relationshipSyncHistoryRepository.insert(history);
    }

    private Map<String, Object> sanitizeManifest(Map<String, Object> manifest) {
        Map<String, Object> result = new LinkedHashMap<>();
        copyString(manifest, result, "schemaVersion");
        copyString(manifest, result, "kbId");
        copyString(manifest, result, "sourceNamespace");
        copyString(manifest, result, "sourceRef");
        copyString(manifest, result, "version");
        result.put("entities", sanitizeObjects(manifest.get("entities"), List.of(
                "externalId", "externalType", "name", "status", "version", "sourceRef", "contentHash")));
        result.put("relations", sanitizeObjects(manifest.get("relations"), List.of(
                "fromExternalId", "toExternalId", "relation", "impactDirection", "sourceRef", "evidenceRef", "version")));
        return result;
    }

    private List<Map<String, Object>> sanitizeObjects(Object value, List<String> fields) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!(value instanceof Collection<?>)) {
            return result;
        }
        for (Object candidate : (Collection<?>) value) {
            if (!(candidate instanceof Map<?, ?>)) {
                continue;
            }
            Map<?, ?> raw = (Map<?, ?>) candidate;
            Map<String, Object> item = new LinkedHashMap<>();
            for (String field : fields) {
                Object fieldValue = raw.get(field);
                if (fieldValue != null) {
                    item.put(field, String.valueOf(fieldValue));
                }
            }
            result.add(item);
        }
        return result;
    }

    private void copyString(Map<String, Object> source, Map<String, Object> target, String field) {
        Object value = source.get(field);
        if (value != null) {
            target.put(field, String.valueOf(value));
        }
    }

    private Map<String, Object> toSourceView(RelationshipSourceEntity source) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", source.getId());
        view.put("kb_id", source.getKbId());
        view.put("source_namespace", source.getSourceNamespace());
        view.put("source_ref", source.getSourceRef());
        view.put("version", source.getVersion());
        view.put("status", source.getStatus());
        view.put("last_synced_at", source.getLastSyncedAt());
        view.put("updated_at", source.getUpdatedAt());
        return view;
    }

    private Map<String, Object> toHistoryView(RelationshipSyncHistoryEntity entry) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entry.getId());
        view.put("source_id", entry.getSourceId());
        view.put("source_namespace", entry.getSourceNamespace());
        view.put("source_ref", entry.getSourceRef());
        view.put("version", entry.getVersion());
        view.put("run_id", entry.getRunId());
        view.put("trace_id", entry.getTraceId());
        view.put("operation_status", entry.getOperationStatus());
        view.put("entity_count", entry.getEntityCount());
        view.put("relation_count", entry.getRelationCount());
        view.put("anchored_entities", entry.getAnchoredEntities());
        view.put("unanchored_entities", entry.getUnanchoredEntities());
        view.put("deleted_relations", entry.getDeletedRelations());
        view.put("deleted_entities", entry.getDeletedEntities());
        view.put("error_summary", entry.getErrorSummary());
        view.put("created_at", entry.getCreatedAt());
        return view;
    }

    private Map<String, Object> withRunMetadata(Map<String, Object> report, RelationshipSyncRunContext runContext) {
        Map<String, Object> result = new LinkedHashMap<>(report);
        result.put("run_id", runContext.getRunId());
        result.put("trace_id", runContext.getTraceId());
        return result;
    }

    private String errorSummary(Object value) {
        if (!(value instanceof Collection<?>) || ((Collection<?>) value).isEmpty()) {
            return null;
        }
        return "relationship source sync reported " + ((Collection<?>) value).size() + " controlled error(s)";
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private Integer integerValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
