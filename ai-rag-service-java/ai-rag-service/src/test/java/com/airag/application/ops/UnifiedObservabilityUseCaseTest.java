package com.airag.application.ops;

import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.repository.AnswerProvenanceRepository;
import com.airag.infrastructure.repository.AuditLogRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** G10 统一可观测视图：聚合、深链拼接、空数据降级。 */
class UnifiedObservabilityUseCaseTest {

    private QueryLogRepository queryLogs;
    private AuditLogRepository audits;
    private AnswerProvenanceRepository provenance;
    private UnifiedObservabilityUseCase useCase;

    @BeforeEach
    void setUp() {
        queryLogs = mock(QueryLogRepository.class);
        audits = mock(AuditLogRepository.class);
        provenance = mock(AnswerProvenanceRepository.class);
        useCase = new UnifiedObservabilityUseCase(queryLogs, audits, provenance);
    }

    @Test
    void aggregatesByTraceId() {
        QueryLogEntity log = new QueryLogEntity();
        log.setId(1L);
        log.setQueryType("ask");
        log.setQueryText("测试问题");
        log.setResultCount(3);
        when(queryLogs.findByTraceId("trace-1")).thenReturn(List.of(log));
        when(provenance.findDiagnosticByQueryLogId(1L)).thenReturn(null);
        AuditLogEntity audit = new AuditLogEntity();
        audit.setId(2L);
        audit.setAction("kb.update");
        audit.setOutcome("success");
        when(audits.findByTraceId(anyString(), anyInt())).thenReturn(List.of(audit));

        Map<String, Object> view = useCase.byTraceId("trace-1", 20);

        assertEquals("trace-1", view.get("traceId"));
        assertNotNull(view.get("otelTraceId"));
        assertNull(view.get("langfuseUrl"), "未配置 base URL 时不臆造链接");
        assertEquals(1, ((List<?>) view.get("queryLogs")).size());
        assertEquals(1, ((List<?>) view.get("audits")).size());
        assertTrue(((List<?>) view.get("diagnostics")).isEmpty());
    }

    @Test
    void buildsLangfuseDeepLink() {
        useCase.setLangfuseTraceUrlForTest("https://lf.local/trace/");
        when(queryLogs.findByTraceId(anyString())).thenReturn(List.of());
        when(audits.findByTraceId(anyString(), anyInt())).thenReturn(List.of());

        Map<String, Object> view = useCase.byTraceId("trace-2", 10);
        String url = (String) view.get("langfuseUrl");
        String otel = (String) view.get("otelTraceId");
        assertEquals("https://lf.local/trace/" + otel, url);
    }

    @Test
    void emptyDataDegradesToEmptyLists() {
        when(queryLogs.findByTraceId(anyString())).thenReturn(List.of());
        when(audits.findByTraceId(anyString(), anyInt())).thenReturn(List.of());
        Map<String, Object> view = useCase.byTraceId("missing", 5);
        assertTrue(((List<?>) view.get("queryLogs")).isEmpty());
        assertTrue(((List<?>) view.get("audits")).isEmpty());
        assertTrue(((List<?>) view.get("diagnostics")).isEmpty());
    }
}
