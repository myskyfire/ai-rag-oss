package com.airag.application.mcp;

import com.airag.application.task.DocumentProgressUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.task.vo.DocumentProgressVO;
import com.airag.infrastructure.entity.ApiKeyScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * MCP ragGetItemProgress 权限与字段裁剪回归测试。
 */
class RagMcpToolServiceItemProgressTest {

    private DocumentProgressUseCase progressUseCase;
    private UnifiedIdentityProvider identityProvider;
    private ApiKeyCapabilityGuard capabilityGuard;
    private RagMcpToolService service;

    @BeforeEach
    void setUp() {
        progressUseCase = mock(DocumentProgressUseCase.class);
        identityProvider = mock(UnifiedIdentityProvider.class);
        capabilityGuard = mock(ApiKeyCapabilityGuard.class);
        service = new RagMcpToolService(null, null, null, null, null, null, null, null,
                null, null, null, progressUseCase, identityProvider, capabilityGuard);
    }

    @Test
    @DisplayName("仅返回受控进度字段，不暴露 taskCode / fileId / payload")
    void shouldReturnControlledFieldsOnly() {
        when(identityProvider.getCurrentIdentity()).thenReturn(new UnifiedIdentity());
        DocumentProgressVO vo = progress(1234567890123456789L);
        vo.setTaskCode("task-internal");
        vo.setTitle("内部标题");
        vo.setDocKey("doc-key");
        when(progressUseCase.getByItem(eq(1234567890123456789L), eq(null))).thenReturn(vo);

        Map<String, Object> result = service.ragGetItemProgress("1234567890123456789");

        verify(capabilityGuard).require(ApiKeyScope.CAP_INGEST);
        assertEquals("success", result.get("taskStatus"));
        assertEquals(100, result.get("progress"));
        assertEquals(1234567890123456789L, result.get("itemId"));
        assertFalse(result.containsKey("taskCode"));
        assertFalse(result.containsKey("fileId"));
        assertFalse(result.containsKey("payload"));
        assertFalse(result.containsKey("title"));
        assertFalse(result.containsKey("docKey"));
    }

    @Test
    @DisplayName("声明了知识库白名单时按白名单收窄，空集仍触发收窄")
    void shouldEnforceDeclaredKbScope() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setScopeEnforcementEnabled(true);
        identity.setAllowedKbIds(new ArrayList<>(List.of(101L, 102L)));
        when(identityProvider.getCurrentIdentity()).thenReturn(identity);
        when(progressUseCase.getByItem(eq(42L), eq(Set.of(101L, 102L)))).thenReturn(progress(42L));

        assertEquals(42L, service.ragGetItemProgress("42").get("itemId"));
        verify(progressUseCase).getByItem(42L, Set.of(101L, 102L));
    }

    @Test
    @DisplayName("空集白名单视为全部知识库拒绝")
    void shouldPassEmptyKbScopeAsDenyAll() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setScopeEnforcementEnabled(true);
        identity.setAllowedKbIds(new ArrayList<>());
        when(identityProvider.getCurrentIdentity()).thenReturn(identity);
        when(progressUseCase.getByItem(eq(42L), eq(Set.of())))
                .thenThrow(new BizException(ErrorCodes.FORBIDDEN, "当前凭证无权访问该知识库"));

        BizException ex = assertThrows(BizException.class,
                () -> service.ragGetItemProgress("42"));
        assertEquals(ErrorCodes.FORBIDDEN, ex.getCode());
        verify(progressUseCase).getByItem(42L, Set.of());
    }

    @Test
    @DisplayName("缺少 ingest 能力时直接拒绝，不进入进度查询")
    void shouldRejectWhenCapabilityMissing() {
        doThrow(new BizException(ErrorCodes.FORBIDDEN, "缺少能力: ingest"))
                .when(capabilityGuard).require(ApiKeyScope.CAP_INGEST);

        assertThrows(BizException.class, () -> service.ragGetItemProgress("42"));
        verifyNoInteractions(progressUseCase);
    }

    @Test
    @DisplayName("itemId 为空时返回参数错误，不进入进度查询")
    void shouldRejectBlankItemId() {
        BizException ex = assertThrows(BizException.class,
                () -> service.ragGetItemProgress(" "));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
        verifyNoInteractions(progressUseCase);
    }

    @Test
    @DisplayName("归属或白名单被用例拒绝时，403 原样向上抛出")
    void shouldPropagateForbiddenFromUseCase() {
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        when(progressUseCase.getByItem(eq(42L), eq(null)))
                .thenThrow(new BizException(ErrorCodes.FORBIDDEN, "无权查看该文档的进度"));

        BizException ex = assertThrows(BizException.class,
                () -> service.ragGetItemProgress("42"));
        assertEquals(ErrorCodes.FORBIDDEN, ex.getCode());
    }

    private DocumentProgressVO progress(Long itemId) {
        DocumentProgressVO vo = new DocumentProgressVO();
        vo.setItemId(itemId);
        vo.setTaskStatus("success");
        vo.setProgress(100);
        vo.setCurrentStage("index");
        vo.setStalled(false);
        vo.setStages(List.of());
        return vo;
    }
}
