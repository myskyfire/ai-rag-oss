package com.airag.domain.tuning.service;

import com.airag.common.exception.BizException;
import com.airag.domain.tuning.dto.CreateTuningTaskCommand;
import com.airag.domain.tuning.dto.TuningTaskCallbackCommand;
import com.airag.infrastructure.entity.EvalCaseEntity;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.entity.TuningTaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.EvalCaseRepository;
import com.airag.infrastructure.repository.EvalDatasetRepository;
import com.airag.infrastructure.repository.TuningTaskRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 参数微调实验领域服务单元测试。
 */
@ExtendWith(MockitoExtension.class)
class TuningDomainServiceTest {

    @Mock
    private TuningTaskRepository tuningTaskRepository;
    @Mock
    private EvalDatasetRepository evalDatasetRepository;
    @Mock
    private EvalCaseRepository evalCaseRepository;
    @Mock
    private PythonServiceGateway pythonServiceGateway;

    private TuningDomainService service() {
        return new TuningDomainService(tuningTaskRepository, evalDatasetRepository,
                evalCaseRepository, pythonServiceGateway);
    }

    private EvalDatasetEntity dataset() {
        EvalDatasetEntity d = new EvalDatasetEntity();
        d.setId(5L);
        d.setDatasetName("ds");
        d.setKbId(10L);
        return d;
    }

    private EvalCaseEntity caseEntity(long id) {
        EvalCaseEntity c = new EvalCaseEntity();
        c.setId(id);
        c.setQuestion("q" + id);
        c.setExpectedChunkIds("[\"c" + id + "\"]");
        return c;
    }

    @Test
    void 创建任务触发Python并入库() {
        when(evalDatasetRepository.findById(5L)).thenReturn(dataset());
        when(evalCaseRepository.findByDatasetId(5L)).thenReturn(List.of(caseEntity(1), caseEntity(2)));
        AtomicReference<TuningTaskEntity> saved = new AtomicReference<>();
        doAnswer(inv -> { saved.set(inv.getArgument(0)); return 1; })
            .when(tuningTaskRepository).insert(any(TuningTaskEntity.class));

        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(5L);
        command.setSearchSpace("{\"top_k\":{\"type\":\"int\",\"low\":5,\"high\":30}}");
        command.setNTrials(5);

        var vo = service().createTask(command, 1L);

        assertTrue(vo.getTaskCode().startsWith("TUNE-"));
        assertEquals("running", vo.getTaskStatus());
        assertNotNull(saved.get());
        assertEquals(5, saved.get().getNTrials());
        // 触发 Python：2 个用例
        verify(pythonServiceGateway).tuningExecute(anyString(), eq(5L), eq(10L),
            anyString(), eq(5), any());
    }

    @Test
    void 数据集不存在时拒绝() {
        when(evalDatasetRepository.findById(99L)).thenReturn(null);
        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(99L);
        command.setSearchSpace("{\"top_k\":{\"type\":\"int\",\"low\":5,\"high\":30}}");
        assertThrows(BizException.class, () -> service().createTask(command, 1L));
        verify(pythonServiceGateway, never()).tuningExecute(anyString(), any(), any(),
            anyString(), anyInt(), any());
    }

    @Test
    void 数据集无用例时拒绝() {
        when(evalDatasetRepository.findById(5L)).thenReturn(dataset());
        when(evalCaseRepository.findByDatasetId(5L)).thenReturn(List.of());
        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(5L);
        command.setSearchSpace("{}");
        assertThrows(BizException.class, () -> service().createTask(command, 1L));
    }

    @Test
    void 非法搜索空间被拒绝() {
        when(evalDatasetRepository.findById(5L)).thenReturn(dataset());
        when(evalCaseRepository.findByDatasetId(5L)).thenReturn(List.of(caseEntity(1)));
        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(5L);
        // int 缺 high → 无有效参数
        command.setSearchSpace("{\"top_k\":{\"type\":\"int\",\"low\":5}}");
        assertThrows(BizException.class, () -> service().createTask(command, 1L));
    }

    @Test
    void 试验次数超限被拒绝() {
        when(evalDatasetRepository.findById(5L)).thenReturn(dataset());
        when(evalCaseRepository.findByDatasetId(5L)).thenReturn(List.of(caseEntity(1)));
        CreateTuningTaskCommand command = new CreateTuningTaskCommand();
        command.setDatasetId(5L);
        command.setSearchSpace("{\"top_k\":{\"type\":\"int\",\"low\":5,\"high\":30}}");
        command.setNTrials(500);
        assertThrows(BizException.class, () -> service().createTask(command, 1L));
    }

    @Test
    void 完成回调写回最优参数与试验结果() {
        TuningTaskEntity entity = new TuningTaskEntity();
        entity.setId(1L);
        entity.setTaskCode("TUNE-ABC");
        entity.setTaskStatus("running");
        when(tuningTaskRepository.findByTaskCode("TUNE-ABC")).thenReturn(entity);

        TuningTaskCallbackCommand command = new TuningTaskCallbackCommand();
        command.setTaskCode("TUNE-ABC");
        command.setTaskStatus("completed");
        command.setCompletedTrials(10);
        command.setBestParams(Map.of("top_k", 20, "search_mode", "hybrid"));
        command.setBestScore(0.876d);
        command.setTrialResults(List.of(Map.of("trial", 1, "score", 0.5)));

        service().handleCallback(command);

        ArgumentCaptor<TuningTaskEntity> captor = ArgumentCaptor.forClass(TuningTaskEntity.class);
        verify(tuningTaskRepository).updateById(captor.capture());
        TuningTaskEntity updated = captor.getValue();
        assertEquals("completed", updated.getTaskStatus());
        assertEquals(10, updated.getCompletedTrials());
        assertEquals(0.876d, updated.getBestScore());
        assertTrue(updated.getBestParams().contains("\"top_k\":20"));
        assertNotNull(updated.getFinishedAt());
    }

    @Test
    void 失败回调写回错误信息() {
        TuningTaskEntity entity = new TuningTaskEntity();
        entity.setTaskCode("TUNE-XYZ");
        entity.setTaskStatus("running");
        when(tuningTaskRepository.findByTaskCode("TUNE-XYZ")).thenReturn(entity);

        TuningTaskCallbackCommand command = new TuningTaskCallbackCommand();
        command.setTaskCode("TUNE-XYZ");
        command.setTaskStatus("failed");
        command.setErrorMessage("qdrant down");

        service().handleCallback(command);

        ArgumentCaptor<TuningTaskEntity> captor = ArgumentCaptor.forClass(TuningTaskEntity.class);
        verify(tuningTaskRepository).updateById(captor.capture());
        assertEquals("failed", captor.getValue().getTaskStatus());
        assertEquals("qdrant down", captor.getValue().getErrorMessage());
    }

    @Test
    void 重复回调被忽略() {
        TuningTaskEntity entity = new TuningTaskEntity();
        entity.setTaskCode("TUNE-DUP");
        entity.setTaskStatus("completed");
        when(tuningTaskRepository.findByTaskCode("TUNE-DUP")).thenReturn(entity);

        TuningTaskCallbackCommand command = new TuningTaskCallbackCommand();
        command.setTaskCode("TUNE-DUP");
        command.setTaskStatus("completed");

        service().handleCallback(command);
        verify(tuningTaskRepository, never()).updateById(any(TuningTaskEntity.class));
    }

    @Test
    void 不存在的任务回调被忽略() {
        when(tuningTaskRepository.findByTaskCode("TUNE-NONE")).thenReturn(null);
        TuningTaskCallbackCommand command = new TuningTaskCallbackCommand();
        command.setTaskCode("TUNE-NONE");
        command.setTaskStatus("completed");
        service().handleCallback(command);
        verify(tuningTaskRepository, never()).updateById(any(TuningTaskEntity.class));
    }
}
