package com.airag.application.audit;

import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 审计日志合规导出测试。
 */
class AuditLogExportUseCaseTest {

    private final AuditLogRepository repo = mock(AuditLogRepository.class);
    private final AuditLogExportUseCase useCase = new AuditLogExportUseCase(repo);

    private AuditLogEntity log(long id, String action) {
        AuditLogEntity e = new AuditLogEntity();
        e.setId(id);
        e.setAction(action);
        e.setActorUserId(7L);
        e.setActorRole("team_admin");
        e.setResourceType("item");
        e.setOutcome("success");
        e.setSuccess(true);
        e.setIp("10.0.0.1");
        e.setPath("/rag/items,with,comma");
        e.setLatencyMs(12);
        e.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 30, 0));
        return e;
    }

    @SuppressWarnings("unchecked")
    private List<AuditLogEntity> captureRows() {
        return List.of(log(1L, "kb.update"), log(2L, "item.create"));
    }

    @Test
    void json导出包含低敏字段且文件名正确() {
        when(repo.findForExport(isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), anyInt())).thenReturn(captureRows());

        AuditLogExportUseCase.ExportResult r = useCase.export(null, null, null, null, null, null, null, "json");

        assertTrue(r.fileName().matches("audit-logs-\\d{8}_\\d{6}\\.json"));
        assertEquals("application/json;charset=UTF-8", r.mimeType());
        assertTrue(r.content().contains("kb.update"));
        assertTrue(r.content().contains("team_admin"));
        assertTrue(r.content().contains("success"));
        assertFalse(r.content().contains("Authorization"));
    }

    @Test
    void csv导出带BOM且转义逗号() {
        when(repo.findForExport(isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), anyInt())).thenReturn(captureRows());

        AuditLogExportUseCase.ExportResult r = useCase.export(null, null, null, null, null, null, null, "csv");

        assertTrue(r.fileName().endsWith(".csv"));
        assertEquals("text/csv;charset=UTF-8", r.mimeType());
        assertTrue(r.content().charAt(0) == '\uFEFF', "CSV 应带 UTF-8 BOM 供 Excel 正确打开");
        String[] lines = r.content().split("\n");
        assertTrue(lines[0].startsWith("\uFEFFid,traceId,actorUserId"));
        assertTrue(r.content().contains("\"/rag/items,with,comma\""), "含逗号的 path 应被引号包裹转义");
        assertEquals(3, lines.length, "表头 + 2 行数据");
    }

    @Test
    void 上限截断生效() {
        ReflectionTestUtils.setField(useCase, "maxRows", 2);
        List<AuditLogEntity> many = new ArrayList<>();
        for (int i = 0; i < 5; i++) many.add(log(i, "a" + i));
        when(repo.findForExport(any(), any(), any(), any(), any(), any(), any(), eq(2)))
                .thenReturn(many);

        AuditLogExportUseCase.ExportResult r = useCase.export(null, null, null, null, null, null, null, "json");

        // usecase 按 limit 再截断一次，确保即使 repository 返回超额也不会突破
        assertTrue(r.content().split("\"id\"").length - 1 <= 2);
    }

    @Test
    void 时间边界日期形式补全末时刻() {
        when(repo.findForExport(isNull(), isNull(), isNull(), isNull(), isNull(),
                any(), any(), anyInt())).thenReturn(List.of());

        useCase.export(null, null, null, null, null, "2026-12-01", "2026-12-17", "json");

        org.mockito.ArgumentCaptor<LocalDateTime> fromCap = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        org.mockito.ArgumentCaptor<LocalDateTime> toCap = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).findForExport(isNull(), isNull(), isNull(), isNull(), isNull(),
                fromCap.capture(), toCap.capture(), anyInt());
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0, 0), fromCap.getValue());
        assertEquals(LocalDateTime.of(2026, 12, 17, 23, 59, 59, 999_999_999), toCap.getValue());
    }

    @Test
    void 非法格式被拒绝() {
        assertThrows(BizException.class,
                () -> useCase.export(null, null, null, null, null, null, null, "xml"));
        verifyNoInteractions(repo);
    }

    @Test
    void 非法时间被拒绝() {
        assertThrows(BizException.class,
                () -> useCase.export(null, null, null, null, null, "not-a-date", null, "json"));
        verifyNoInteractions(repo);
    }
}
