package com.airag.controller;

import com.airag.application.item.KnowledgeItemTaskCallbackUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.TaskCallbackRequest;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InternalTaskCallbackControllerTest {

    private static final String CALLBACK_ID = "callback-task-id-0001";
    private static final String CALLER_SYS_ID = "internal-python-worker";

    @Mock
    private KnowledgeItemTaskCallbackUseCase callbackUseCase;
    @Mock
    private CallbackInboxRepository callbackInboxRepository;
    @Mock
    private HttpServletRequest servletRequest;

    private InternalTaskCallbackController controller;

    @BeforeEach
    void setUp() {
        TraceIdHolder.clear();
        controller = new InternalTaskCallbackController(callbackUseCase, callbackInboxRepository);
    }

    @AfterEach
    void tearDown() {
        TraceIdHolder.clear();
    }

    @Test
    void shouldMapWorkerCallbackAndPreserveIncomingTraceId() {
        TaskCallbackRequest request = callbackRequest("INDEX-20260814-001", "success");
        request.setDetail(Map.of("indexedChunks", 3, "sourceRef", "story-3"));
        request.setTraceId("worker-trace-001");
        TaskDetailVO task = task("INDEX-20260814-001", "success");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.TASK_CALLBACK), eq("INDEX-20260814-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.NEW);
        when(callbackUseCase.accept(any(TaskCallbackCommand.class))).thenReturn(task);

        ApiResponse<TaskDetailVO> response = controller.callback(servletRequest, request);

        ArgumentCaptor<TaskCallbackCommand> commandCaptor = ArgumentCaptor.forClass(TaskCallbackCommand.class);
        verify(callbackUseCase).accept(commandCaptor.capture());
        TaskCallbackCommand command = commandCaptor.getValue();
        assertEquals(CALLBACK_ID, command.getCallbackId());
        assertEquals("INDEX-20260814-001", command.getTaskCode());
        assertEquals("success", command.getTaskStatus());
        assertEquals(Map.of("indexedChunks", 3, "sourceRef", "story-3"), command.getDetail());
        assertSame(task, response.getData());
        assertEquals("worker-trace-001", response.getTraceId());
    }

    @Test
    void shouldRetainCurrentTraceWhenWorkerDoesNotProvideOne() {
        TraceIdHolder.set("request-trace-002");
        TaskCallbackRequest request = callbackRequest("PARSE-20260814-002", "failed");
        request.setDetail(Map.of("error", "parse failed"));
        TaskDetailVO task = task("PARSE-20260814-002", "failed");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.TASK_CALLBACK), eq("PARSE-20260814-002"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.NEW);
        when(callbackUseCase.accept(any(TaskCallbackCommand.class))).thenReturn(task);

        ApiResponse<TaskDetailVO> response = controller.callback(servletRequest, request);

        assertEquals("request-trace-002", response.getTraceId());
        verify(callbackUseCase).accept(any(TaskCallbackCommand.class));
    }

    @Test
    void shouldIgnoreDuplicateCallbackWithoutReapplyingBusinessState() {
        TaskCallbackRequest request = callbackRequest("INDEX-20260814-001", "success");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.TASK_CALLBACK), eq("INDEX-20260814-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.DUPLICATE);

        ApiResponse<TaskDetailVO> response = controller.callback(servletRequest, request);

        assertNull(response.getData());
        verify(callbackUseCase, never()).accept(any());
    }

    @Test
    void shouldRejectWhenSameCallbackIdConflictsWithAnotherTask() {
        TaskCallbackRequest request = callbackRequest("INDEX-20260814-001", "success");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.TASK_CALLBACK), eq("INDEX-20260814-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.CONFLICT);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> controller.callback(servletRequest, request));

        assertEquals(409, exception.getStatusCode().value());
        verify(callbackUseCase, never()).accept(any());
    }

    @Test
    void shouldTreatMismatchedBodyCallbackIdAsIndependentCallback() {
        TaskCallbackRequest request = callbackRequest("INDEX-20260814-001", "success");
        request.setCallbackId("callback-task-id-0002");
        TaskDetailVO task = task("INDEX-20260814-001", "success");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq("callback-task-id-0002"),
                eq(CallbackInboxRepository.TASK_CALLBACK), eq("INDEX-20260814-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.NEW);
        when(callbackUseCase.accept(any(TaskCallbackCommand.class))).thenReturn(task);

        ApiResponse<TaskDetailVO> response = controller.callback(servletRequest, request);

        assertSame(task, response.getData());
        verify(callbackUseCase).accept(any());
    }

    private TaskCallbackRequest callbackRequest(String taskCode, String taskStatus) {
        TaskCallbackRequest request = new TaskCallbackRequest();
        request.setCallbackId(CALLBACK_ID);
        request.setTaskCode(taskCode);
        request.setTaskStatus(taskStatus);
        return request;
    }

    private TaskDetailVO task(String taskCode, String taskStatus) {
        TaskDetailVO task = new TaskDetailVO();
        task.setTaskCode(taskCode);
        task.setTaskStatus(taskStatus);
        return task;
    }
}
