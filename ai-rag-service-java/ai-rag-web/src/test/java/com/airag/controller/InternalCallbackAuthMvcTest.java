package com.airag.controller;

import com.airag.application.item.KnowledgeItemTaskCallbackUseCase;
import com.airag.common.exception.GlobalExceptionHandler;
import com.airag.domain.eval.service.EvalDomainService;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.infrastructure.repository.CallbackInboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 内部回调在网关放行后走应用层免登，仅保留业务幂等校验。
 */
class InternalCallbackAuthMvcTest {

    private static final String TASK_CALLBACK_ID = "callback-task-mvc-0001";
    private static final String EVAL_CALLBACK_ID = "callback-eval-mvc-0001";
    private static final String INTERNAL_CALLER = "internal-python-worker";

    @Test
    void taskCallbackWithoutAppLayerSignatureCanReachController() throws Exception {
        KnowledgeItemTaskCallbackUseCase useCase = mock(KnowledgeItemTaskCallbackUseCase.class);
        CallbackInboxRepository inbox = mock(CallbackInboxRepository.class);
        when(useCase.accept(any())).thenReturn(mock(TaskDetailVO.class));
        when(inbox.claim(eq(INTERNAL_CALLER), eq(TASK_CALLBACK_ID), eq(CallbackInboxRepository.TASK_CALLBACK),
                eq("T1"), any())).thenReturn(CallbackInboxRepository.ClaimResult.NEW);
        MockMvc mvc = taskMvc(useCase, inbox);

        mvc.perform(post("/internal/rag/tasks/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callbackId\":\"" + TASK_CALLBACK_ID + "\",\"taskCode\":\"T1\",\"taskStatus\":\"success\"}"))
                .andExpect(status().isOk());

        verify(useCase, times(1)).accept(any());
    }

    @Test
    void conflictingTaskCallbackStillReturns409() throws Exception {
        KnowledgeItemTaskCallbackUseCase useCase = mock(KnowledgeItemTaskCallbackUseCase.class);
        CallbackInboxRepository inbox = mock(CallbackInboxRepository.class);
        when(inbox.claim(eq(INTERNAL_CALLER), eq(TASK_CALLBACK_ID), eq(CallbackInboxRepository.TASK_CALLBACK),
                eq("T1"), any())).thenReturn(CallbackInboxRepository.ClaimResult.CONFLICT);
        MockMvc mvc = taskMvc(useCase, inbox);

        mvc.perform(post("/internal/rag/tasks/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callbackId\":\"" + TASK_CALLBACK_ID + "\",\"taskCode\":\"T1\",\"taskStatus\":\"success\"}"))
                .andExpect(status().isConflict());

        verify(useCase, never()).accept(any());
    }

    @Test
    void evalCallbackWithoutAppLayerSignatureCanReachController() throws Exception {
        EvalDomainService evalService = mock(EvalDomainService.class);
        CallbackInboxRepository inbox = mock(CallbackInboxRepository.class);
        when(inbox.claim(eq(INTERNAL_CALLER), eq(EVAL_CALLBACK_ID), eq(CallbackInboxRepository.EVAL_CALLBACK),
                eq("E1"), any())).thenReturn(CallbackInboxRepository.ClaimResult.NEW);
        MockMvc mvc = evalMvc(evalService, inbox);

        mvc.perform(post("/internal/rag/eval/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callbackId\":\"" + EVAL_CALLBACK_ID + "\",\"taskCode\":\"E1\",\"taskStatus\":\"completed\"}"))
                .andExpect(status().isOk());

        verify(evalService, times(1)).handleCallback(any());
    }

    private MockMvc taskMvc(KnowledgeItemTaskCallbackUseCase useCase, CallbackInboxRepository inbox) {
        return MockMvcBuilders.standaloneSetup(new InternalTaskCallbackController(useCase, inbox))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private MockMvc evalMvc(EvalDomainService evalService, CallbackInboxRepository inbox) {
        return MockMvcBuilders.standaloneSetup(new InternalEvalCallbackController(evalService, inbox))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }
}
