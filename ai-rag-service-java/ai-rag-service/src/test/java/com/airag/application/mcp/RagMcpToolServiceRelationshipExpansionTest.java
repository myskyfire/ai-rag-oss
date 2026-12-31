package com.airag.application.mcp;

import com.airag.application.search.AskUseCase;
import com.airag.application.search.SearchUseCase;
import com.airag.common.exception.BizException;
import com.airag.domain.search.dto.AskCommand;
import com.airag.domain.search.dto.SearchOverrides;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.AskResponse;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.infrastructure.entity.ApiKeyScope;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP ragSearch / ragAnswer 关系扩展透传与参数校验回归测试。
 */
class RagMcpToolServiceRelationshipExpansionTest {

    private SearchUseCase searchUseCase;
    private AskUseCase askUseCase;
    private ApiKeyCapabilityGuard capabilityGuard;
    private RagMcpToolService service;

    @BeforeEach
    void setUp() {
        searchUseCase = mock(SearchUseCase.class);
        askUseCase = mock(AskUseCase.class);
        capabilityGuard = mock(ApiKeyCapabilityGuard.class);
        service = new RagMcpToolService(searchUseCase, askUseCase, null, null, null, null, null,
                null, null, null, null, null, null, capabilityGuard);
    }

    private SearchRequest.RelationshipExpansion validExpansion() {
        SearchRequest.RelationshipExpansion expansion = new SearchRequest.RelationshipExpansion();
        expansion.setEnabled(true);
        expansion.setSourceNamespace("points-prd");
        expansion.setAnchorEntityIds(List.of("story-3"));
        expansion.setMaxHops(1);
        expansion.setNeighborLimit(50);
        expansion.setChunkLimit(50);
        expansion.setAllowedRelations(List.of("dependsOn"));
        return expansion;
    }

    @Test
    void ragSearchShouldForwardRelationshipExpansionAndKeepRetrieveCapability() {
        when(searchUseCase.search(any())).thenReturn(new SearchResponse());
        SearchRequest.RelationshipExpansion expansion = validExpansion();

        service.ragSearch("影响面", null, null, 5, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, expansion);

        verify(capabilityGuard).require(ApiKeyScope.CAP_RETRIEVE);
        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchUseCase).search(captor.capture());
        assertNotNull(captor.getValue().getRelationshipExpansion());
        assertTrue(Boolean.TRUE.equals(captor.getValue().getRelationshipExpansion().getEnabled()));
        assertEquals("points-prd", captor.getValue().getRelationshipExpansion().getSourceNamespace());
        assertEquals(List.of("story-3"), captor.getValue().getRelationshipExpansion().getAnchorEntityIds());
    }

    @Test
    void ragSearchWithoutRelationshipExpansionShouldStayDisabledByDefault() {
        when(searchUseCase.search(any())).thenReturn(new SearchResponse());

        service.ragSearch("普通检索", null, null, 5, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchUseCase).search(captor.capture());
        assertEquals(null, captor.getValue().getRelationshipExpansion());
    }

    @Test
    void ragAnswerShouldForwardSearchOverridesRelationshipExpansionAndRequireChatCapability() {
        when(askUseCase.ask(any())).thenReturn(mock(AskResponse.class));
        SearchOverrides overrides = new SearchOverrides();
        overrides.setRelationshipExpansion(validExpansion());

        service.ragAnswer("问题", null, 8, true, overrides);

        verify(capabilityGuard).require(ApiKeyScope.CAP_CHAT);
        ArgumentCaptor<AskCommand> captor = ArgumentCaptor.forClass(AskCommand.class);
        verify(askUseCase).ask(captor.capture());
        assertNotNull(captor.getValue().getSearchOverrides());
        assertNotNull(captor.getValue().getSearchOverrides().getRelationshipExpansion());
        assertTrue(Boolean.TRUE.equals(captor.getValue().getSearchOverrides().getRelationshipExpansion().getEnabled()));
        assertEquals("points-prd", captor.getValue().getSearchOverrides().getRelationshipExpansion().getSourceNamespace());
    }

    @Test
    void disabledExpansionShouldBypassRequiredFieldValidation() {
        SearchRequest.RelationshipExpansion expansion = new SearchRequest.RelationshipExpansion();
        assertFalse(Boolean.TRUE.equals(expansion.getEnabled()));
        expansion.validate(); // 不抛异常

        expansion.setEnabled(false);
        expansion.validate(); // 显式关闭同样不校验必填项
    }

    @Test
    void enabledExpansionShouldRejectMissingNamespaceAndAnchorsOrOutOfRangeValues() {
        SearchRequest.RelationshipExpansion missingNamespace = new SearchRequest.RelationshipExpansion();
        missingNamespace.setEnabled(true);
        missingNamespace.setAnchorEntityIds(List.of("story-3"));
        assertThrows(BizException.class, missingNamespace::validate);

        SearchRequest.RelationshipExpansion missingAnchors = new SearchRequest.RelationshipExpansion();
        missingAnchors.setEnabled(true);
        missingAnchors.setSourceNamespace("points-prd");
        assertThrows(BizException.class, missingAnchors::validate);

        SearchRequest.RelationshipExpansion badHops = validExpansion();
        badHops.setMaxHops(3);
        assertThrows(BizException.class, badHops::validate);

        SearchRequest.RelationshipExpansion badNeighbor = validExpansion();
        badNeighbor.setNeighborLimit(201);
        assertThrows(BizException.class, badNeighbor::validate);

        SearchRequest.RelationshipExpansion badAnchor = validExpansion();
        badAnchor.setAnchorEntityIds(List.of(""));
        assertThrows(BizException.class, badAnchor::validate);
    }
}