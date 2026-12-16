package com.airag.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.application.datasource.DataSourceUseCase;
import com.airag.application.datasource.SourceSyncPreviewUseCase;
import com.airag.common.response.PageVO;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DataSourceControllerTest {

    @Mock
    private DataSourceUseCase dataSourceUseCase;
    @Mock
    private SourceSyncPreviewUseCase sourceSyncPreviewUseCase;

    private DataSourceController controller;

    @BeforeEach
    void setUp() {
        controller = new DataSourceController(dataSourceUseCase, sourceSyncPreviewUseCase);
    }

    @Test
    void shouldReturnRunOrientedResponseOnTriggerSync() {
        when(dataSourceUseCase.triggerSync(eq(1L), eq("full"), eq(true))).thenReturn(run("run-1", "accepted"));

        SourceSyncRunVO data = controller.triggerSync(1L, triggerRequest("full", true)).getData();

        assertNotNull(data);
        assertEquals("run-1", data.getRunCode());
        assertEquals("accepted", data.getStatus());
        verify(dataSourceUseCase).triggerSync(1L, "full", true);
    }

    @Test
    void shouldDefaultToNullRequestWhenBodyAbsent() {
        when(dataSourceUseCase.triggerSync(eq(1L), eq(null), eq(null))).thenReturn(run("run-2", "accepted"));

        SourceSyncRunVO data = controller.triggerSync(1L, null).getData();

        assertNotNull(data);
        assertEquals("run-2", data.getRunCode());
        verify(dataSourceUseCase).triggerSync(1L, null, null);
    }

    @Test
    void shouldReturnPagedRunList() {
        PageVO<SourceSyncRunVO> page = PageVO.of(1, 20, 2L, List.of(run("run-1", "accepted"), run("run-2", "completed")));
        when(dataSourceUseCase.listSyncRuns(1L, 1, 20)).thenReturn(page);

        PageVO<SourceSyncRunVO> data = controller.listSyncRuns(1L, 1, 20).getData();

        assertEquals(2L, data.getTotal());
        assertEquals(2, data.getList().size());
        assertEquals("run-1", data.getList().get(0).getRunCode());
        verify(dataSourceUseCase).listSyncRuns(1L, 1, 20);
    }

    @Test
    void shouldReturnSingleRun() {
        when(dataSourceUseCase.getSyncRun(1L, 500L)).thenReturn(run("run-1", "accepted"));

        SourceSyncRunVO data = controller.getSyncRun(1L, 500L).getData();

        assertEquals("run-1", data.getRunCode());
        verify(dataSourceUseCase).getSyncRun(1L, 500L);
    }

    @Test
    void shouldReturnNewRunOnRetry() {
        when(dataSourceUseCase.retrySyncRun(1L, 500L)).thenReturn(run("run-3", "accepted"));

        SourceSyncRunVO data = controller.retrySyncRun(1L, 500L).getData();

        assertEquals("run-3", data.getRunCode());
        verify(dataSourceUseCase).retrySyncRun(1L, 500L);
    }

    private DataSourceController.SyncTriggerRequest triggerRequest(String syncScope, Boolean force) {
        DataSourceController.SyncTriggerRequest request = new DataSourceController.SyncTriggerRequest();
        request.setSyncScope(syncScope);
        request.setForce(force);
        return request;
    }

    private SourceSyncRunVO run(String runCode, String status) {
        SourceSyncRunVO vo = new SourceSyncRunVO();
        vo.setRunCode(runCode);
        vo.setStatus(status);
        vo.setTask(new TaskSummaryVO(900L, "sync", "pending"));
        return vo;
    }
}
