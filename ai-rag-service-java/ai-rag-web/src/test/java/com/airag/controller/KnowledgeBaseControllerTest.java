package com.airag.controller;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.kb.KnowledgeBaseWriteUseCase;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseControllerTest {

    @Mock
    private KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    @Mock
    private KnowledgeBaseWriteUseCase knowledgeBaseWriteUseCase;
    @Mock
    private PermissionCheckService permissionCheckService;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private RelationshipSourceUseCase relationshipSourceUseCase;

    private KnowledgeBaseController controller;

    @BeforeEach
    void setUp() {
        controller = new KnowledgeBaseController(
                knowledgeBaseQueryUseCase,
                knowledgeBaseWriteUseCase,
                permissionCheckService,
                pythonServiceGateway,
                relationshipSourceUseCase);
    }

    @Test
    void shouldAuthorizeThenForwardDeclaredSourceFilter() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> graph = Map.of("nodes", List.of(), "edges", List.of());
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(pythonServiceGateway.graphFullGraph("101", "declared", "points-prd")).thenReturn(graph);

        ApiResponse<Map<String, Object>> response = controller.getGraphData(101L, "declared", "points-prd");

        assertEquals(graph, response.getData());
        verify(permissionCheckService).requireAccess("kb", 101L, "team", 200L, 300L);
        verify(pythonServiceGateway).graphFullGraph("101", "declared", "points-prd");
    }

    @Test
    void shouldRejectInvalidSourceKindBeforeReadingKnowledgeBase() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> controller.getGraphData(101L, "cypher", null));

        assertEquals("sourceKind must be inferred, declared, or all", error.getMessage());
        verifyNoInteractions(knowledgeBaseQueryUseCase, permissionCheckService, pythonServiceGateway);
    }

    @Test
    void shouldRejectTooLongNamespaceBeforeReadingKnowledgeBase() {
        String namespace = "x".repeat(65);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> controller.getGraphData(101L, "declared", namespace));

        assertEquals("sourceNamespace length must not exceed 64", error.getMessage());
        verifyNoInteractions(knowledgeBaseQueryUseCase, permissionCheckService, pythonServiceGateway);
    }

    @Test
    void shouldNotCallPythonWhenPermissionCheckRejectsAccess() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        org.mockito.Mockito.doThrow(new IllegalStateException("forbidden"))
                .when(permissionCheckService)
                .requireAccess("kb", 101L, "team", 200L, 300L);

        assertThrows(IllegalStateException.class,
                () -> controller.getGraphData(101L, "all", "points-prd"));

        verify(pythonServiceGateway, never()).graphFullGraph(any(), any(), any());
    }

    @Test
    void shouldValidateManifestOnlyAfterKnowledgeBaseAuthorization() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> manifest = Map.of("kbId", "101", "sourceNamespace", "points-prd");
        Map<String, Object> report = Map.of("accepted", true, "dry_run", true);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(pythonServiceGateway.validateRelationshipSource(manifest)).thenReturn(report);

        ApiResponse<Map<String, Object>> response = controller.validateRelationshipSource(101L, manifest);

        assertEquals(report, response.getData());
        verify(permissionCheckService).requireAccess("kb", 101L, "team", 200L, 300L);
        verify(pythonServiceGateway).validateRelationshipSource(manifest);
    }

    @Test
    void shouldRejectRelationshipManifestForAnotherKnowledgeBaseBeforePythonCall() {
        Map<String, Object> manifest = Map.of("kbId", "102", "sourceNamespace", "points-prd");
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> controller.syncRelationshipSource(101L, false, manifest));

        assertEquals("manifest kbId must match path kbId", error.getMessage());
        verify(pythonServiceGateway, never()).syncRelationshipSource(any(), eq(false));
    }

    @Test
    void shouldReadRelationshipSourceHistoryOnlyAfterKnowledgeBaseAuthorization() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> sourceList = Map.of("sources", List.of(), "history", Map.of());
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(relationshipSourceUseCase.list(101L, "points-prd", 1, 20)).thenReturn(sourceList);

        ApiResponse<Map<String, Object>> response = controller.listRelationshipSources(101L, "points-prd", 1, 20);

        assertEquals(sourceList, response.getData());
        verify(permissionCheckService).requireAccess("kb", 101L, "team", 200L, 300L);
        verify(relationshipSourceUseCase).list(101L, "points-prd", 1, 20);
    }

    @Test
    void shouldRerunRegisteredRelationshipSourceAfterKnowledgeBaseAuthorization() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> report = Map.of("accepted", true);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(relationshipSourceUseCase.rerun(101L, 500L, false)).thenReturn(report);

        ApiResponse<Map<String, Object>> response = controller.rerunRelationshipSource(101L, 500L, false);

        assertEquals(report, response.getData());
        verify(permissionCheckService).requireAccess("kb", 101L, "team", 200L, 300L);
        verify(relationshipSourceUseCase).rerun(101L, 500L, false);
    }

    @Test
    void shouldRejectTooLongRelationshipSourceNamespaceBeforeHistoryLookup() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> controller.listRelationshipSources(101L, "x".repeat(65), 1, 20));

        assertEquals("sourceNamespace length must not exceed 64", error.getMessage());
        verifyNoInteractions(relationshipSourceUseCase);
    }

    @Test
    void shouldPersistOnlyRealRelationshipSyncResults() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> manifest = Map.of("kbId", "101", "sourceNamespace", "points-prd");
        Map<String, Object> report = Map.of("accepted", true);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(pythonServiceGateway.syncRelationshipSource(eq(manifest), eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(report);

        ApiResponse<Map<String, Object>> response = controller.syncRelationshipSource(101L, false, manifest);

        assertNotNull(response.getData().get("run_id"));
        assertNotNull(response.getData().get("trace_id"));
        verify(relationshipSourceUseCase).record(eq(101L), eq(manifest), eq(report), any(RelationshipSyncRunContext.class));
    }

    @Test
    void shouldNotPersistDryRunRelationshipSyncResult() {
        KnowledgeBaseDetailVO kb = knowledgeBase(101L);
        Map<String, Object> manifest = Map.of("kbId", "101", "sourceNamespace", "points-prd");
        Map<String, Object> report = Map.of("accepted", true, "dry_run", true);
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(kb);
        when(pythonServiceGateway.syncRelationshipSource(manifest, true)).thenReturn(report);

        controller.syncRelationshipSource(101L, true, manifest);

        verify(relationshipSourceUseCase, never()).record(any(), any(), any());
    }

    private KnowledgeBaseDetailVO knowledgeBase(Long id) {
        KnowledgeBaseDetailVO kb = new KnowledgeBaseDetailVO();
        kb.setId(id);
        kb.setVisibilityScope("team");
        kb.setTeamId(200L);
        kb.setOwnerId(300L);
        return kb;
    }
}
