package com.airag.application.datasource;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataSourceUseCaseTest {

    @Mock
    private DataSourceRepository dataSourceRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private SourceSyncRunRepository sourceSyncRunRepository;
    @Mock
    private KnowledgeItemDomainService knowledgeItemDomainService;

    private DataSourceUseCase service() {
        return new DataSourceUseCase(dataSourceRepository, taskRepository, sourceSyncRunRepository,
            knowledgeItemDomainService);
    }

    private DataSourceEntity feishuSource(String status) {
        DataSourceEntity source = new DataSourceEntity();
        source.setId(1L);
        source.setKbId(101L);
        source.setSourceType(SourceType.FEISHU);
        source.setStatus(status);
        source.setConfigJson("{\"docId\":\"doc-123\",\"docUrl\":\"https://x/docx/doc-123\","
            + "\"credentialCipher\":\"v1.abc.def\",\"appSecret\":\"s3cret\",\"appId\":\"app-id\",\"foo\":\"bar\"}");
        return source;
    }

    private TaskEntity pendingTask() {
        TaskEntity task = new TaskEntity();
        task.setId(900L);
        task.setTaskCode("TASK_SYNC_1_ABC");
        task.setTaskType(TaskType.SYNC);
        task.setTaskStatus(TaskStatus.PENDING);
        return task;
    }

    private void stubRunAndTaskCreation() {
        doAnswer(inv -> {
            SourceSyncRunEntity run = inv.getArgument(0);
            run.setId(500L);
            return null;
        }).when(sourceSyncRunRepository).insert(any(SourceSyncRunEntity.class));
        when(taskRepository.createSyncTask(anyLong(), anyString(), anyLong(), any())).thenReturn(pendingTask());
    }

    @Test
    void shouldRejectWhenSourceNotFound() {
        when(dataSourceRepository.findById(1L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service().triggerSync(1L, "full", true));

        assertEquals(ErrorCodes.RESOURCE_NOT_FOUND, ex.getCode());
        verify(sourceSyncRunRepository, never()).insert(any());
        verify(taskRepository, never()).createSyncTask(anyLong(), anyString(), anyLong(), any());
    }

    @Test
    void shouldRejectWhenSourceDisabled() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("disabled"));

        BizException ex = assertThrows(BizException.class, () -> service().triggerSync(1L, "full", true));

        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
        verify(sourceSyncRunRepository, never()).insert(any());
    }

    @Test
    void shouldRejectUnsupportedSyncScope() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));

        BizException ex = assertThrows(BizException.class, () -> service().triggerSync(1L, "weird", true));

        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
        verify(sourceSyncRunRepository, never()).insert(any());
    }

    @Test
    void shouldRejectNonFeishuSourceForSync() {
        DataSourceEntity source = feishuSource("active");
        source.setSourceType(SourceType.JIRA);
        when(dataSourceRepository.findById(1L)).thenReturn(source);

        BizException ex = assertThrows(BizException.class, () -> service().triggerSync(1L, "incremental", false));

        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
        verify(sourceSyncRunRepository, never()).insert(any());
    }

    @Test
    void shouldCreateRunAndTaskWithWhitelistOnlyPayload() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));
        stubRunAndTaskCreation();

        SourceSyncRunVO vo = service().triggerSync(1L, "full", true);

        assertNotNull(vo.getRunCode());
        assertEquals("accepted", vo.getStatus());
        assertEquals("full", vo.getSyncScope());
        assertEquals(true, vo.getForce());
        assertEquals("feishu", vo.getSourceType());
        assertNotNull(vo.getTask());
        assertEquals("TASK_SYNC_1_ABC", vo.getTask().getTaskCode());
        assertEquals("sync", vo.getTask().getTaskType());

        InOrder order = inOrder(sourceSyncRunRepository, taskRepository);
        order.verify(sourceSyncRunRepository).insert(any(SourceSyncRunEntity.class));
        order.verify(taskRepository).createSyncTask(eq(1L), eq("feishu"), eq(101L), any());
        order.verify(sourceSyncRunRepository).bindTaskCode(500L, "TASK_SYNC_1_ABC");

        ArgumentCaptor<Map> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskRepository).createSyncTask(eq(1L), eq("feishu"), eq(101L), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        assertEquals(500L, payload.get("sourceSyncRunId"));
        assertEquals("full", payload.get("syncScope"));
        assertEquals(true, payload.get("force"));
        assertEquals(vo.getRunCode(), payload.get("sourceSyncRunCode"));
        assertEquals(vo.getTraceId(), payload.get("traceId"));

        JSONObject sourceConfig = JSONUtil.parseObj((String) payload.get("sourceConfig"));
        assertEquals("doc-123", sourceConfig.getStr("docId"));
        assertEquals("https://x/docx/doc-123", sourceConfig.getStr("docUrl"));
        assertTrue(sourceConfig.containsKey("credentialCipher"));
        assertFalse(sourceConfig.containsKey("appSecret"));
        assertFalse(sourceConfig.containsKey("appId"));
        assertFalse(sourceConfig.containsKey("foo"));
    }

    @Test
    void shouldListSyncRunsWithPagingAndNullTask() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));
        Page<SourceSyncRunEntity> page = new Page<>(1, 20);
        SourceSyncRunEntity run = new SourceSyncRunEntity();
        run.setId(500L);
        run.setRunCode("run-1");
        run.setStatus("completed");
        run.setSyncScope("full");
        page.setRecords(List.of(run));
        page.setTotal(1L);
        when(sourceSyncRunRepository.selectPage(eq(1L), eq(1), eq(20))).thenReturn(page);

        PageVO<SourceSyncRunVO> result = service().listSyncRuns(1L, 1, 20);

        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getList().size());
        assertEquals("run-1", result.getList().get(0).getRunCode());
        assertEquals("completed", result.getList().get(0).getStatus());
        assertNull(result.getList().get(0).getTask());
    }

    @Test
    void shouldDefaultPageWhenArgumentsMissing() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));
        when(sourceSyncRunRepository.selectPage(eq(1L), eq(1), eq(20)))
            .thenReturn(new Page<>(1, 20));

        service().listSyncRuns(1L, null, 0);

        verify(sourceSyncRunRepository).selectPage(eq(1L), eq(1), eq(20));
    }

    @Test
    void shouldRejectRetryWhenRunIsNotFailed() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));
        SourceSyncRunEntity run = new SourceSyncRunEntity();
        run.setId(500L);
        run.setStatus("completed");
        when(sourceSyncRunRepository.findByIdAndDataSourceId(500L, 1L)).thenReturn(run);

        BizException ex = assertThrows(BizException.class, () -> service().retrySyncRun(1L, 500L));

        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
        verify(taskRepository, never()).createSyncTask(anyLong(), anyString(), anyLong(), any());
    }

    @Test
    void shouldCreateNewRunWhenRetryingFailedRun() {
        when(dataSourceRepository.findById(1L)).thenReturn(feishuSource("active"));
        SourceSyncRunEntity failedRun = new SourceSyncRunEntity();
        failedRun.setId(500L);
        failedRun.setStatus("failed");
        failedRun.setSyncScope("full");
        failedRun.setForce(true);
        when(sourceSyncRunRepository.findByIdAndDataSourceId(500L, 1L)).thenReturn(failedRun);
        stubRunAndTaskCreation();

        SourceSyncRunVO vo = service().retrySyncRun(1L, 500L);

        assertEquals("accepted", vo.getStatus());
        assertEquals("full", vo.getSyncScope());
        assertEquals(true, vo.getForce());
        assertNotNull(vo.getTask());
        verify(sourceSyncRunRepository).insert(any(SourceSyncRunEntity.class));
        verify(sourceSyncRunRepository).bindTaskCode(500L, "TASK_SYNC_1_ABC");
    }

    @Test
    void shouldCreateApiPushDataSourceThroughBuiltinDescriptor() {
        when(dataSourceRepository.save(any(DataSourceEntity.class))).thenAnswer(inv -> {
            DataSourceEntity entity = inv.getArgument(0);
            entity.setId(88L);
            return entity;
        });
        com.airag.domain.datasource.dto.CreateDataSourceCommand command =
            new com.airag.domain.datasource.dto.CreateDataSourceCommand();
        command.setSourceType("api_push");
        command.setSourceName("CRM 推送入口");
        command.setKbId(101L);
        command.setConfigJson("{}");

        com.airag.domain.datasource.vo.DataSourceVO vo = service().create(command);

        ArgumentCaptor<DataSourceEntity> captor = ArgumentCaptor.forClass(DataSourceEntity.class);
        verify(dataSourceRepository).save(captor.capture());
        assertEquals("api_push", captor.getValue().getSourceType());
        assertEquals("active", captor.getValue().getStatus());
        assertEquals("api_push", vo.getSourceType());
        assertEquals("{}", vo.getConfigJson());
    }

    @Test
    void shouldPersistScheduledSyncPolicy() {
        when(dataSourceRepository.save(any(DataSourceEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        com.airag.domain.datasource.dto.CreateDataSourceCommand command =
            new com.airag.domain.datasource.dto.CreateDataSourceCommand();
        command.setSourceType("url_import");
        command.setSourceName("定时同步源");
        command.setKbId(101L);
        command.setSyncMode("schedule");
        command.setRefreshIntervalSec(300);
        command.setDocUrl("https://example.com/docs");
        command.setConfigJson("{}");

        com.airag.domain.datasource.vo.DataSourceVO vo = service().create(command);

        ArgumentCaptor<DataSourceEntity> captor = ArgumentCaptor.forClass(DataSourceEntity.class);
        verify(dataSourceRepository).save(captor.capture());
        assertEquals("schedule", captor.getValue().getSyncMode());
        assertEquals(300, captor.getValue().getRefreshIntervalSec());
        assertEquals("schedule", vo.getSyncMode());
        assertEquals(300, vo.getRefreshIntervalSec());
    }

    @Test
    void shouldRejectTooFrequentRefreshInterval() {
        com.airag.domain.datasource.dto.CreateDataSourceCommand command =
            new com.airag.domain.datasource.dto.CreateDataSourceCommand();
        command.setSourceType("url_import");
        command.setSourceName("过密同步源");
        command.setKbId(101L);
        command.setSyncMode("schedule");
        command.setRefreshIntervalSec(10);

        BizException ex = assertThrows(BizException.class, () -> service().create(command));

        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
        verify(dataSourceRepository, never()).save(any(DataSourceEntity.class));
    }

    @Test
    void shouldClearIntervalWhenSwitchingBackToManual() {
        DataSourceEntity existing = feishuSource("active");
        existing.setSyncMode("schedule");
        existing.setRefreshIntervalSec(600);
        when(dataSourceRepository.findById(1L)).thenReturn(existing);
        when(dataSourceRepository.update(eq(1L), any(DataSourceEntity.class)))
            .thenAnswer(inv -> inv.getArgument(1));

        com.airag.domain.datasource.dto.UpdateDataSourceCommand command =
            new com.airag.domain.datasource.dto.UpdateDataSourceCommand();
        command.setSyncMode("manual");

        com.airag.domain.datasource.vo.DataSourceVO vo = service().update(1L, command);

        assertEquals("manual", vo.getSyncMode());
        assertNull(vo.getRefreshIntervalSec());
    }
}
