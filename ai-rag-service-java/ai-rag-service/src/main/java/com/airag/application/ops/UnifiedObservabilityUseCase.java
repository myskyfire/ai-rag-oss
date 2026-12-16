package com.airag.application.ops;

import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.observability.ObservabilityIds;
import com.airag.infrastructure.repository.AnswerProvenanceRepository;
import com.airag.infrastructure.repository.AuditLogRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * G10 统一可观测查询视图（对标 WeKnora 单一 UI）。
 *
 * <p>按 traceId 串起 Langfuse 深链、log_query、审计记录、诊断快照；<b>只做聚合查询与跳转链接，
 * 不重复造存储</b>。所有数据来自既有仓储，缺数据返回空列表而不是报错。</p>
 */
@Component
public class UnifiedObservabilityUseCase {

    private final QueryLogRepository queryLogRepository;
    private final AuditLogRepository auditLogRepository;
    private final AnswerProvenanceRepository provenanceRepository;

    /** Langfuse trace 详情页 base URL，用于拼深链；为空时链接为 null（不臆造地址）。 */
    @Value("${rag.observability.langfuse-trace-url:}")
    private String langfuseTraceUrl;

    public UnifiedObservabilityUseCase(QueryLogRepository queryLogRepository,
                                       AuditLogRepository auditLogRepository,
                                       AnswerProvenanceRepository provenanceRepository) {
        this.queryLogRepository = queryLogRepository;
        this.auditLogRepository = auditLogRepository;
        this.provenanceRepository = provenanceRepository;
    }

    /** 按 traceId 聚合；limit 限制各子列表条数。 */
    public Map<String, Object> byTraceId(String traceId, int limit) {
        int n = Math.max(1, Math.min(limit, 100));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("traceId", traceId);
        String otelTraceId = ObservabilityIds.traceId(traceId);
        result.put("otelTraceId", otelTraceId);
        result.put("langfuseUrl", buildLangfuseUrl(otelTraceId));

        List<QueryLogEntity> logs = queryLogRepository.findByTraceId(traceId);
        List<Map<String, Object>> queryLogs = new ArrayList<>();
        List<Map<String, Object>> diagnostics = new ArrayList<>();
        for (QueryLogEntity log : logs) {
            if (queryLogs.size() >= n) {
                break;
            }
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("id", log.getId());
            l.put("queryType", log.getQueryType());
            l.put("queryText", log.getQueryText());
            l.put("resultCount", log.getResultCount());
            l.put("latencyMs", log.getLatencyMs());
            l.put("cacheStatus", log.getCacheStatus());
            l.put("callPurpose", log.getCallPurpose());
            l.put("createdAt", log.getCreatedAt());
            queryLogs.add(l);
            // 诊断快照按 queryLogId 关联合并（只读）
            var snap = provenanceRepository.findDiagnosticByQueryLogId(log.getId());
            if (snap != null) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("queryLogId", log.getId());
                d.put("schemaVersion", snap.getSchemaVersion());
                d.put("summaryJson", snap.getSummaryJson());
                d.put("checksum", snap.getChecksum());
                d.put("createdAt", snap.getCreatedAt());
                diagnostics.add(d);
            }
        }
        result.put("queryLogs", queryLogs);

        List<Map<String, Object>> audits = new ArrayList<>();
        for (AuditLogEntity audit : auditLogRepository.findByTraceId(traceId, n)) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", audit.getId());
            a.put("action", audit.getAction());
            a.put("resourceType", audit.getResourceType());
            a.put("outcome", audit.getOutcome());
            a.put("actorRole", audit.getActorRole());
            a.put("statusCode", audit.getStatusCode());
            a.put("createdAt", audit.getCreatedAt());
            audits.add(a);
        }
        result.put("audits", audits);
        result.put("diagnostics", diagnostics);
        return result;
    }

    private String buildLangfuseUrl(String otelTraceId) {
        if (langfuseTraceUrl == null || langfuseTraceUrl.isBlank()) {
            return null;
        }
        String base = langfuseTraceUrl.endsWith("/") ? langfuseTraceUrl : langfuseTraceUrl + "/";
        return base + otelTraceId;
    }

    void setLangfuseTraceUrlForTest(String url) {
        this.langfuseTraceUrl = url;
    }
}
