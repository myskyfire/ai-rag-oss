package com.airag.infrastructure.scheduler;

import com.airag.application.datasource.ConnectorRegistry;
import com.airag.application.datasource.DataSourceUseCase;
import com.airag.application.datasource.spi.Capability;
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
 * ACL 周期全量重拉调度器：开关、ACL 能力过滤、防重叠、Redis 多实例去重与失败释放抢占。
 */
class AclRefreshSchedulerTest {

    private DataSourceRepository dataSourceRepository;
    private SourceSyncRunRepository sourceSyncRunRepository;
    private DataSourceUseCase dataSourceUseCase;
    private ConnectorRegistry connectorRegistry;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private AclRefreshScheduler scheduler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        dataSourceRepository = mock(DataSourceRepository.class);
        sourceSyncRunRepository = mock(SourceSyncRunRepository.class);
        dataSourceUseCase = mock(DataSourceUseCase.class);
        connectorRegistry = mock(ConnectorRegistry.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        scheduler = new AclRefreshScheduler(
            dataSourceRepository, sourceSyncRunRepository, dataSourceUseCase, connectorRegistry, redisTemplate);
        scheduler.setEnabledForTest(true);
        scheduler.setBatchSizeForTest(50);
        scheduler.setIntervalMsForTest(300_000L);
    }

    private DataSourceEntity source(long id, String type) {
        DataSourceEntity entity = new DataSourceEntity();
        entity.setId(id);
        entity.setSourceType(type);
        entity.setStatus("active");
        return entity;
    }

    private SourceSyncRunEntity run(String status) {
        SourceSyncRunEntity entity = new SourceSyncRunEntity();
        entity.setStatus(status);
        entity.setAcceptedAt(LocalDateTime.now().minusMinutes(10));
        entity.setRunCode("RUN-1");
        return entity;
    }

    @Test
    void disabledDoesNotScan() {
        scheduler.setEnabledForTest(false);
        scheduler.fireAclRefresh();
        verify(dataSourceRepository, never()).findActiveSources();
        verify(dataSourceUseCase, never()).triggerAclRefresh(anyLong());
    }

    @Test
    void eligibleAclSourceDispatchesWithClaim() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(11L, "feishu")));
        when(connectorRegistry.hasCapability("feishu", Capability.ACL)).thenReturn(true);
        when(sourceSyncRunRepository.findLatestByDataSourceId(11L)).thenReturn(run("completed"));
        when(valueOperations.setIfAbsent(eq("rag:ds-acl-refresh-claim:11"), eq("1"), any(Duration.class)))
            .thenReturn(true);

        scheduler.fireAclRefresh();

        verify(dataSourceUseCase).triggerAclRefresh(11L);
        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).setIfAbsent(
            eq("rag:ds-acl-refresh-claim:11"), eq("1"), ttl.capture());
        assertEquals(Duration.ofSeconds(300), ttl.getValue());
    }

    @Test
    void nonAclSourceIsSkipped() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(12L, "url_import")));
        when(connectorRegistry.hasCapability("url_import", Capability.ACL)).thenReturn(false);

        scheduler.fireAclRefresh();

        verify(valueOperations, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(dataSourceUseCase, never()).triggerAclRefresh(anyLong());
    }

    @Test
    void inFlightRunPreventsOverlap() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(13L, "feishu")));
        when(connectorRegistry.hasCapability("feishu", Capability.ACL)).thenReturn(true);
        when(sourceSyncRunRepository.findLatestByDataSourceId(13L)).thenReturn(run("processing"));

        scheduler.fireAclRefresh();

        verify(dataSourceUseCase, never()).triggerAclRefresh(anyLong());
    }

    @Test
    void claimLossPreventsDuplicateDispatchAcrossInstances() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(14L, "feishu")));
        when(connectorRegistry.hasCapability("feishu", Capability.ACL)).thenReturn(true);
        when(sourceSyncRunRepository.findLatestByDataSourceId(14L)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("rag:ds-acl-refresh-claim:14"), eq("1"), any(Duration.class)))
            .thenReturn(false);

        scheduler.fireAclRefresh();

        verify(dataSourceUseCase, never()).triggerAclRefresh(anyLong());
    }

    @Test
    void dispatchFailureReleasesClaim() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(15L, "feishu")));
        when(connectorRegistry.hasCapability("feishu", Capability.ACL)).thenReturn(true);
        when(sourceSyncRunRepository.findLatestByDataSourceId(15L)).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("rag:ds-acl-refresh-claim:15"), eq("1"), any(Duration.class)))
            .thenReturn(true);
        doThrow(new IllegalStateException("db down"))
            .when(dataSourceUseCase).triggerAclRefresh(15L);

        scheduler.fireAclRefresh();

        verify(redisTemplate).delete("rag:ds-acl-refresh-claim:15");
    }

    @Test
    void redisOutageFallsBackToDbOverlapCheck() {
        when(dataSourceRepository.findActiveSources()).thenReturn(List.of(source(16L, "feishu")));
        when(connectorRegistry.hasCapability("feishu", Capability.ACL)).thenReturn(true);
        when(sourceSyncRunRepository.findLatestByDataSourceId(16L)).thenReturn(run("completed"));
        when(redisTemplate.opsForValue()).thenThrow(new IllegalStateException("redis down"));

        scheduler.fireAclRefresh();

        verify(dataSourceUseCase).triggerAclRefresh(16L);
    }
}
