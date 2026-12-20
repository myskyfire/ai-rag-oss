package com.airag.infrastructure.scheduler;

import com.airag.application.audit.AuditLogExportUseCase;
import com.airag.domain.item.port.ObjectStorage;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 审计日志定时外发：默认关闭、对象存储未启用跳过、成功落库 key、失败降级。 */
class AuditLogExportSchedulerTest {

    private AuditLogExportUseCase exportUseCase;
    private ObjectStorage objectStorage;
    private AuditLogExportScheduler scheduler;

    @BeforeEach
    void setUp() {
        exportUseCase = mock(AuditLogExportUseCase.class);
        objectStorage = mock(ObjectStorage.class);
        when(objectStorage.isEnabled()).thenReturn(true);
        scheduler = new AuditLogExportScheduler(exportUseCase, objectStorage);
        scheduler.setKeyPrefixForTest("audit-exports");
    }

    @Test
    void scheduledExportSkippedWhenDisabled() {
        scheduler.setEnabledForTest(false);
        scheduler.scheduledExport();
        verify(exportUseCase, never()).export(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void exportOnceSkippedWhenStorageDisabled() {
        when(objectStorage.isEnabled()).thenReturn(false);
        String key = scheduler.exportOnce(LocalDate.of(2026, 12, 17));
        assertNull(key);
        verify(exportUseCase, never()).export(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void exportOnceWritesJsonToObjectStorage() {
        scheduler.setEnabledForTest(true);
        AuditLogExportUseCase.ExportResult result =
                new AuditLogExportUseCase.ExportResult("audit.json", "[{\"id\":1}]", "application/json");
        when(exportUseCase.export(isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("2026-12-17"), eq("2026-12-17"), eq("json"))).thenReturn(result);

        String key = scheduler.exportOnce(LocalDate.of(2026, 12, 17));

        assertEquals("audit-exports/2026/12/audit-logs-20261217.json", key);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(objectStorage).putObject(eq(key), bytes.capture(), eq("application/json;charset=UTF-8"));
        assertEquals("[{\"id\":1}]", new String(bytes.getValue(), StandardCharsets.UTF_8));
    }

    @Test
    void exportOnceDegradesOnFailure() {
        scheduler.setEnabledForTest(true);
        when(exportUseCase.export(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("db down"));
        String key = scheduler.exportOnce(LocalDate.of(2026, 12, 17));
        assertNull(key, "失败返回 null 而不是抛异常，不影响调度器后续轮次");
        verify(objectStorage, never()).putObject(anyString(), any(byte[].class), anyString());
    }

    @Test
    void defaultDisabled() {
        assertTrue(!scheduler.isEnabled(), "定时外发默认关闭，不改变既有行为");
    }
}
