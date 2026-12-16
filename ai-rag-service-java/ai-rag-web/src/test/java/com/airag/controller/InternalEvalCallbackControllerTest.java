package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.controller.request.EvalTaskCallbackRequest;
import com.airag.domain.eval.service.EvalDomainService;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InternalEvalCallbackControllerTest {

    private static final String CALLBACK_ID = "callback-eval-id-0001";
    private static final String CALLER_SYS_ID = "internal-python-worker";

    @Mock
    private EvalDomainService evalDomainService;
    @Mock
    private CallbackInboxRepository callbackInboxRepository;
    @Mock
    private HttpServletRequest servletRequest;

    @Test
    void shouldProcessFirstCallbackOnly() {
        InternalEvalCallbackController controller = controller();
        EvalTaskCallbackRequest request = request();
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.EVAL_CALLBACK), eq("EVAL-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.NEW);

        controller.handleCallback(servletRequest, request);

        verify(evalDomainService).handleCallback(any());
    }

    @Test
    void shouldIgnoreDuplicateCallbackWithoutReapplyingState() {
        InternalEvalCallbackController controller = controller();
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.EVAL_CALLBACK), eq("EVAL-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.DUPLICATE);

        ApiResponse<Void> response = controller.handleCallback(servletRequest, request());

        assertNull(response.getData());
        verify(evalDomainService, never()).handleCallback(any());
    }

    @Test
    void shouldRejectWhenSameCallbackIdConflictsWithAnotherTask() {
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq(CALLBACK_ID),
                eq(CallbackInboxRepository.EVAL_CALLBACK), eq("EVAL-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.CONFLICT);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> controller().handleCallback(servletRequest, request()));

        assertEquals(409, exception.getStatusCode().value());
        verify(evalDomainService, never()).handleCallback(any());
    }

    @Test
    void shouldTreatMismatchedBodyCallbackIdAsIndependentCallback() {
        InternalEvalCallbackController controller = controller();
        EvalTaskCallbackRequest request = request();
        request.setCallbackId("callback-eval-id-0002");
        when(callbackInboxRepository.claim(eq(CALLER_SYS_ID), eq("callback-eval-id-0002"),
                eq(CallbackInboxRepository.EVAL_CALLBACK), eq("EVAL-001"), any()))
                .thenReturn(CallbackInboxRepository.ClaimResult.NEW);

        controller.handleCallback(servletRequest, request);

        verify(evalDomainService).handleCallback(any());
    }

    private InternalEvalCallbackController controller() {
        return new InternalEvalCallbackController(evalDomainService, callbackInboxRepository);
    }

    private EvalTaskCallbackRequest request() {
        EvalTaskCallbackRequest request = new EvalTaskCallbackRequest();
        request.setCallbackId(CALLBACK_ID);
        request.setTaskCode("EVAL-001");
        request.setTaskStatus("completed");
        return request;
    }
}
