package com.airag.infrastructure.scheduler;

import com.airag.application.datasource.DataSourceUseCase;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部数据源定时轮询调度器：开关、到期判定、防重叠与 Redis 多实例去重。
 */
class DataSourceSyncSchedulerTest {

    private DataSourceRepository dataSourceRepository;
    private SourceSyncRunRepository sourceSyncRunRepository;
    private DataSourceUseCase dataSourceUseCase;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private DataSourceSyncScheduler scheduler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        dataSourceRepository = mock(DataSourceRepository.class);
        sourceSyncRunRepository = mock(SourceSyncRunRepository.class);
        dataSourceUseCase = mock(DataSourceUseCase.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        scheduler = new DataSourceSyncScheduler(
            dataSourceRepository, sourceSyncRunRepository, dataSourceUseCase, redisTemplate);
        scheduler.setEnabledForTest(true);
        scheduler.setBatchSizeForTest(50);
    }

    private DataSourceEntity scheduledSource(long id, int intervalSec) {
        DataSourceEntity entity = new DataSourceEntity();
        entity.setId(id);
        entity.setSyncMode("schedule");
        entity.setStatus("active");
        entity.setRefreshIntervalSec(intervalSec);
        return entity;
    }

    private SourceSyncRunEntity run(String status, LocalDateTime acceptedAt) {
        SourceSyncRunEntity entity = new SourceSyncRunEntity();
        entity.setStatus(status);
        entity.setAcceptedAt(acceptedAt);
        entity.setRunCode("RUN-1");
        return entity;
    }

    @Test
    void disabledDoesNotScan() {
        scheduler.setEnabledForTest(false);
        scheduler.fireDueSources();
        verify(dataSourceRepository, never()).findActiveScheduledSources();
        verify(dataSourceUseCase, never()).triggerSync(anyLong(), anyString(), any());
    }

    @Test
    void dueSourceDispatchesIncrementalSyncWithClaim() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(11L, 300)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(11L))
            .thenReturn(run("completed", LocalDateTime.now().minusMinutes(10)));
        when(valueOperations.setIfAbsent(eq("rag:ds-sync-claim:11"), eq("1"), any(Duration.class)))
            .thenReturn(true);

        scheduler.fireDueSources();

        verify(dataSourceUseCase).triggerSync(11L, "incremental", false);
        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).setIfAbsent(eq("rag:ds-sync-claim:11"), eq("1"), ttl.capture());
        assertEquals(Duration.ofSeconds(300), ttl.getValue());
    }

    @Test
    void notDueSourceIsSkipped() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(12L, 3600)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(12L))
            .thenReturn(run("completed", LocalDateTime.now().minusMinutes(5)));

        scheduler.fireDueSources();

        verify(valueOperations, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(dataSourceUseCase, never()).triggerSync(anyLong(), anyString(), any());
    }

    @Test
    void inFlightRunPreventOverlap() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(13L, 60)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(13L))
            .thenReturn(run("processing", LocalDateTime.now().minusHours(2)));

        scheduler.fireDueSources();

        verify(dataSourceUseCase, never()).triggerSync(anyLong(), anyString(), any());
    }

    @Test
    void claimLossPreventsDuplicateDispatchAcrossInstances() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(14L, 300)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(14L)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("rag:ds-sync-claim:14"), eq("1"), any(Duration.class)))
            .thenReturn(false);

        scheduler.fireDueSources();

        verify(dataSourceUseCase, never()).triggerSync(anyLong(), anyString(), any());
    }

    @Test
    void dispatchFailureReleasesClaim() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(15L, 300)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(15L)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("rag:ds-sync-claim:15"), eq("1"), any(Duration.class)))
            .thenReturn(true);
        doThrow(new IllegalStateException("db down"))
            .when(dataSourceUseCase).triggerSync(15L, "incremental", false);

        scheduler.fireDueSources();

        verify(redisTemplate).delete("rag:ds-sync-claim:15");
    }

    @Test
    void invalidIntervalIsSkipped() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(16L, 10)));
        scheduler.fireDueSources();
        verify(dataSourceUseCase, never()).triggerSync(anyLong(), anyString(), any());
    }

    @Test
    void redisOutageFallsBackToDbOverlapCheck() {
        when(dataSourceRepository.findActiveScheduledSources()).thenReturn(List.of(scheduledSource(17L, 300)));
        when(sourceSyncRunRepository.findLatestByDataSourceId(17L))
            .thenReturn(run("completed", LocalDateTime.now().minusMinutes(10)));
        when(redisTemplate.opsForValue()).thenThrow(new IllegalStateException("redis down"));

        scheduler.fireDueSources();

        verify(dataSourceUseCase).triggerSync(17L, "incremental", false);
    }
}
