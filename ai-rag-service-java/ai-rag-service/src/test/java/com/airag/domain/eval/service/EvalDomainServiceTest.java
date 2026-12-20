package com.airag.domain.eval.service;

import com.airag.domain.eval.dto.CreateTaskCommand;
import com.airag.domain.eval.dto.EvalTaskCallbackCommand;
import com.airag.domain.eval.vo.EvalTaskVO;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.entity.EvalTaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.EvalBaselineRepository;
import com.airag.infrastructure.repository.EvalCaseLabelRepository;
import com.airag.infrastructure.repository.EvalCaseRepository;
import com.airag.infrastructure.repository.EvalDatasetRepository;
import com.airag.infrastructure.repository.EvalGateRepository;
import com.airag.infrastructure.repository.EvalResultRepository;
import com.airag.infrastructure.repository.EvalTaskRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvalDomainServiceTest {

    @Mock
    private EvalDatasetRepository evalDatasetRepository;
    @Mock
    private EvalCaseRepository evalCaseRepository;
    @Mock
    private EvalCaseLabelRepository evalCaseLabelRepository;
    @Mock
    private EvalTaskRepository evalTaskRepository;
    @Mock
    private EvalResultRepository evalResultRepository;
    @Mock
    private QueryLogRepository queryLogRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private EvalBaselineRepository evalBaselineRepository;
    @Mock
    private EvalGateRepository evalGateRepository;
    @Mock
    private ModelDomainService modelDomainService;
    @Mock
    private KnowledgeBaseDomainService knowledgeBaseDomainService;
    @Mock
    private ApiKeyResolver apiKeyResolver;

    @Test
    void failedCallbackMustSetFinishedAt() {
        EvalTaskEntity existingTask = new EvalTaskEntity();
        existingTask.setId(1L);
        existingTask.setTaskCode("EVAL-001");
        existingTask.setTaskStatus("running");
        existingTask.setStartedAt(LocalDateTime.now().minusMinutes(1));
        when(evalTaskRepository.findByTaskCode("EVAL-001")).thenReturn(existingTask);

        EvalTaskCallbackCommand command = new EvalTaskCallbackCommand();
        command.setCallbackId("callback-eval-test-0001");
        command.setTaskCode("EVAL-001");
        command.setTaskStatus("failed");
        command.setErrorMessage("worker failure");

        service().handleCallback(command);

        ArgumentCaptor<LocalDateTime> finishedAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(evalTaskRepository).updateStatus(eq("EVAL-001"), eq("failed"),
                eq(existingTask.getStartedAt()), finishedAt.capture(), eq("worker failure"));
        assertNotNull(finishedAt.getValue());
    }

    @Test
    void cancelledCallbackMustSetFinishedAt() {
        EvalTaskEntity existingTask = new EvalTaskEntity();
        existingTask.setId(1L);
        existingTask.setTaskCode("EVAL-002");
        existingTask.setTaskStatus("running");
        existingTask.setStartedAt(LocalDateTime.now().minusMinutes(1));
        when(evalTaskRepository.findByTaskCode("EVAL-002")).thenReturn(existingTask);

        EvalTaskCallbackCommand command = new EvalTaskCallbackCommand();
        command.setCallbackId("callback-eval-test-0002");
        command.setTaskCode("EVAL-002");
        command.setTaskStatus("cancelled");

        service().handleCallback(command);

        ArgumentCaptor<LocalDateTime> finishedAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(evalTaskRepository).updateStatus(eq("EVAL-002"), eq("cancelled"),
                eq(existingTask.getStartedAt()), finishedAt.capture(), eq(null));
        assertNotNull(finishedAt.getValue());
    }

    @Test
    void triggerFailureMustPersistAndReturnTerminalFailedTask() {
        EvalDatasetEntity dataset = new EvalDatasetEntity();
        dataset.setId(9L);
        dataset.setCaseCount(0);
        when(evalDatasetRepository.findById(9L)).thenReturn(dataset);
        when(evalCaseRepository.findByDatasetId(9L)).thenReturn(java.util.List.of());
        doThrow(new IllegalStateException("gateway unavailable"))
                .when(pythonServiceGateway).evalExecute(any(), any(), any(), any(), any());

        CreateTaskCommand command = new CreateTaskCommand();
        command.setDatasetId(9L);
        EvalTaskVO result = service().createTask(command, 88L);

        assertEquals("failed", result.getTaskStatus());
        assertNotNull(result.getFinishedAt());
        ArgumentCaptor<String> errorMessage = ArgumentCaptor.forClass(String.class);
        verify(evalTaskRepository).updateStatus(any(), eq("failed"), eq(null), any(LocalDateTime.class),
                errorMessage.capture());
        org.junit.jupiter.api.Assertions.assertTrue(errorMessage.getValue().startsWith("触发 Python 评测执行失败:"));
    }

    // ── 能力 6：门禁判定查询（供 CI 调用） ──

    @Test
    void gateVerdictBlocksWhenGateFailed() {
        EvalTaskEntity task = gateTask("completed", "fail", "abc123");
        when(evalTaskRepository.findById(1L)).thenReturn(task);

        java.util.Map<String, Object> result = service().getGateVerdict(1L);

        assertEquals(Boolean.TRUE, result.get("blocking"));
        assertEquals("fail", result.get("gateStatus"));
        assertEquals("abc123", result.get("provenanceChecksum"), "需可追溯到具体提交（方案验收标准 2）");
    }

    @Test
    void gateVerdictDoesNotBlockOnReportOnly() {
        when(evalTaskRepository.findById(2L)).thenReturn(gateTask("completed", "report_only", null));

        java.util.Map<String, Object> result = service().getGateVerdict(2L);

        assertEquals(Boolean.FALSE, result.get("blocking"));
    }

    @Test
    void gateVerdictDoesNotBlockWhenTaskNotFinished() {
        // 未完成时不能把「还没跑完」当成「阻断」，否则 CI 在正常流程里会误挂
        when(evalTaskRepository.findById(3L)).thenReturn(gateTask("running", null, null));

        java.util.Map<String, Object> result = service().getGateVerdict(3L);

        assertEquals(Boolean.FALSE, result.get("blocking"));
        assertEquals("评测任务尚未结束，无法判定门禁", result.get("reason"));
    }

    @Test
    void gateVerdictHandlesNoGateConfigured() {
        when(evalTaskRepository.findById(4L)).thenReturn(gateTask("completed", "none", null));

        java.util.Map<String, Object> result = service().getGateVerdict(4L);

        assertEquals(Boolean.FALSE, result.get("blocking"));
        assertEquals("该知识库未配置门禁策略", result.get("reason"));
    }

    @Test
    void gateVerdictThrowsWhenTaskMissing() {
        when(evalTaskRepository.findById(99L)).thenReturn(null);

        com.airag.common.exception.BizException ex =
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.airag.common.exception.BizException.class,
                        () -> service().getGateVerdict(99L));
        assertEquals("评测任务不存在", ex.getMessage());
    }

    private EvalTaskEntity gateTask(String status, String gateStatus, String provenance) {
        EvalTaskEntity task = new EvalTaskEntity();
        task.setId(1L);
        task.setTaskCode("EVAL-GATE-001");
        task.setKbId(10L);
        task.setDatasetId(20L);
        task.setTaskStatus(status);
        task.setGateStatus(gateStatus);
        task.setProvenanceChecksum(provenance);
        return task;
    }

    private EvalDomainService service() {
        return new EvalDomainService(evalDatasetRepository, evalCaseRepository, evalCaseLabelRepository,
                evalTaskRepository, evalResultRepository, queryLogRepository, knowledgeBaseRepository,
                pythonServiceGateway, evalBaselineRepository, evalGateRepository, new EvalGateEvaluator(),
                modelDomainService, knowledgeBaseDomainService, apiKeyResolver);
    }
}
