package com.airag.infrastructure.scheduler;

import com.airag.infrastructure.repository.AuditLogRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G7 审计保留期清扫：禁用开关、分批循环、失败降级。 */
class AuditLogRetentionSchedulerTest {

    private AuditLogRepository repository;
    private AuditLogRetentionScheduler scheduler;

    @BeforeEach
    void setUp() {
        repository = mock(AuditLogRepository.class);
        scheduler = new AuditLogRetentionScheduler(repository);
        scheduler.setBatchSizeForTest(2);
    }

    @Test
    void disabledWhenRetentionDaysIsZero() {
        scheduler.setRetentionDaysForTest(0);
        int deleted = scheduler.purge();
        assertEquals(0, deleted);
        verify(repository, never()).deleteBefore(any(), anyInt());
    }

    @Test
    void deletesInBatchesUntilEmpty() {
        scheduler.setRetentionDaysForTest(30);
        when(repository.deleteBefore(any(LocalDateTime.class), anyInt()))
                .thenReturn(2, 2, 1); // 两批满 + 一批不足 → 停止

        int deleted = scheduler.purge();

        assertEquals(5, deleted);
        verify(repository, times(3)).deleteBefore(any(LocalDateTime.class), anyInt());
        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repository, times(3)).deleteBefore(cutoff.capture(), anyInt());
        // cutoff 应约为 now-30d，允许几秒误差
        LocalDateTime expected = LocalDateTime.now().minusDays(30);
        assertEquals(expected.toLocalDate(), cutoff.getValue().toLocalDate());
    }

    @Test
    void failureDegradesGracefully() {
        scheduler.setRetentionDaysForTest(30);
        when(repository.deleteBefore(any(), anyInt())).thenThrow(new RuntimeException("db down"));
        int deleted = scheduler.purge();
        assertEquals(0, deleted, "失败不抛异常，下轮按时间窗重试");
    }
}
