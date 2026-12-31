package com.airag.application.model;

import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.UpdateModelCommand;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ModelUseCase 单元测试：验证对 ModelDomainService 的委托与日志不破坏调用链。
 */
@ExtendWith(MockitoExtension.class)
class ModelUseCaseTest {

    @Mock
    private ModelDomainService modelDomainService;

    @InjectMocks
    private ModelUseCase modelUseCase;

    private ModelVO vo(Long id, String code) {
        ModelVO vo = new ModelVO();
        vo.setId(id);
        vo.setModelCode(code);
        vo.setModelName("name-" + code);
        vo.setModelType("llm");
        return vo;
    }

    @Test
    void create应委托domain并返回结果() {
        CreateModelCommand command = new CreateModelCommand();
        command.setModelCode("qwen-max");
        command.setModelName("Qwen Max");
        command.setModelType("llm");
        when(modelDomainService.create(command)).thenReturn(vo(1L, "qwen-max"));

        ModelVO result = modelUseCase.create(command);

        assertEquals(1L, result.getId());
        assertEquals("qwen-max", result.getModelCode());
        verify(modelDomainService).create(command);
    }

    @Test
    void update应按id委托domain() {
        UpdateModelCommand command = new UpdateModelCommand();
        command.setModelName("new name");
        when(modelDomainService.update(5L, command)).thenReturn(vo(5L, "gpt-x"));

        ModelVO result = modelUseCase.update(5L, command);

        assertEquals(5L, result.getId());
        verify(modelDomainService).update(5L, command);
    }

    @Test
    void delete与setDefault与cancelDefault应原样委托() {
        modelUseCase.delete(7L);
        modelUseCase.setDefault(7L);
        modelUseCase.cancelDefault(7L);

        verify(modelDomainService).delete(7L);
        verify(modelDomainService).setDefault(7L);
        verify(modelDomainService).cancelDefault(7L);
    }

    @Test
    void list查询应透传domain结果() {
        when(modelDomainService.listEnabled()).thenReturn(List.of(vo(1L, "a"), vo(2L, "b")));
        when(modelDomainService.listByType("embedding")).thenReturn(List.of(vo(3L, "e")));

        assertEquals(2, modelUseCase.listEnabled().size());
        assertSame("e", modelUseCase.listByType("embedding").get(0).getModelCode());
    }

    @Test
    void list查询应按source透传domain结果() {
        when(modelDomainService.listEnabled("team")).thenReturn(List.of(vo(1L, "team-only")));
        when(modelDomainService.listByType("llm", "trial")).thenReturn(List.of(vo(2L, "trial-llm")));

        assertSame("team-only", modelUseCase.listEnabled("team").get(0).getModelCode());
        assertSame("trial-llm", modelUseCase.listByType("llm", "trial").get(0).getModelCode());
        verify(modelDomainService).listEnabled("team");
        verify(modelDomainService).listByType("llm", "trial");
    }
}
