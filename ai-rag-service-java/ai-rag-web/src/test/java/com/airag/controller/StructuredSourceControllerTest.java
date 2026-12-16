package com.airag.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.structuredsource.core.StructuredSourcePublishUseCase;
import com.airag.common.exception.BizException;
import com.airag.controller.request.StructuredSourcePublishRequest;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StructuredSourceControllerTest {

    @Mock
    private StructuredSourcePublishUseCase publishUseCase;
    @Mock
    private UnifiedIdentityProvider identityProvider;
    @Mock
    private KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;

    private StructuredSourceController controller;

    @BeforeEach
    void setUp() {
        controller = new StructuredSourceController(publishUseCase, identityProvider, knowledgeBaseQueryUseCase);
    }

    @Test
    void shouldRequireIdempotencyHeaderBeforePublishing() {
        assertThrows(BizException.class, () -> controller.publish("points-prd", "", request()));
    }

    @Test
    void shouldRejectNonCrossSystemIdentity() {
        when(identityProvider.getCurrentIdentity()).thenReturn(new UnifiedIdentity());

        assertThrows(BizException.class, () -> controller.publish("points-prd", "key-1", request()));
    }

    @Test
    void shouldRejectUnknownKbCode() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setCrossSystem(true);
        identity.setSourceSystemId("upstream-a");
        when(identityProvider.getCurrentIdentity()).thenReturn(identity);
        when(knowledgeBaseQueryUseCase.getByCode("points-prd")).thenReturn(null);

        assertThrows(BizException.class, () -> controller.publish("points-prd", "key-1", request()));
    }

    @Test
    void shouldDeriveSourceSystemAndKbIdFromIdentityAndKbCode() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setCrossSystem(true);
        identity.setSourceSystemId("upstream-a");
        when(identityProvider.getCurrentIdentity()).thenReturn(identity);
        KnowledgeBaseDetailVO kb = new KnowledgeBaseDetailVO();
        kb.setId(101L);
        kb.setKbCode("points-prd");
        when(knowledgeBaseQueryUseCase.getByCode("points-prd")).thenReturn(kb);
        when(publishUseCase.publish(any())).thenReturn(Map.of("entityCount", 1));

        assertEquals(1, controller.publish("points-prd", "key-1", request()).getData().get("entityCount"));
        verify(publishUseCase).publish(org.mockito.ArgumentMatchers.argThat(command ->
                "upstream-a".equals(command.getSourceSystemId())
                        && "key-1".equals(command.getIdempotencyKey())
                        && "points-prd".equals(command.getKbCode())
                        && Long.valueOf(101L).equals(command.getKbId())));
    }

    private StructuredSourcePublishRequest request() {
        StructuredSourcePublishRequest request = new StructuredSourcePublishRequest();
        request.setSourceType("prd");
        request.setSourceRef("prd:demo");
        request.setTemplateId("points-prd-json");
        request.setTemplateVersion("1");
        request.setInputFormat("application/json");
        request.setContent(Map.of());
        return request;
    }
}
