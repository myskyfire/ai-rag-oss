package com.airag.application.relationship;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.response.PageVO;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import com.airag.infrastructure.entity.RelationshipSyncHistoryEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.infrastructure.repository.RelationshipSourceRepository;
import com.airag.infrastructure.repository.RelationshipSyncHistoryRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RelationshipSourceUseCaseTest {

    @Mock
    private RelationshipSourceRepository relationshipSourceRepository;
    @Mock
    private RelationshipSyncHistoryRepository relationshipSyncHistoryRepository;
    @Mock
    private PythonServiceGateway pythonServiceGateway;

    @Test
    void shouldPersistSanitizedSnapshotAndControlledHistory() {
        RelationshipSourceUseCase useCase = new RelationshipSourceUseCase(
                relationshipSourceRepository, relationshipSyncHistoryRepository, pythonServiceGateway);
        Map<String, Object> manifest = Map.of(
                "schemaVersion", "1.0",
                "kbId", "101",
                "sourceNamespace", "points-prd",
                "sourceRef", "points-prd:test_neo:graph",
                "version", "v1",
                "unexpected", "must-not-persist",
                "entities", List.of(Map.of(
                        "externalId", "story-3",
                        "externalType", "story",
                        "name", "积分任务",
                        "description", "must-not-persist",
                        "sourceRef", "points-prd:test_neo:story-3")),
                "relations", List.of(Map.of(
                        "fromExternalId", "story-3",
                        "toExternalId", "story-2",
                        "relation", "dependsOn",
                        "evidence", "must-not-persist",
                        "evidenceRef", "points-prd:test_neo:story-3")));
        Map<String, Object> report = Map.of(
                "accepted", true,
                "entity_count", 1,
                "relation_count", 1,
                "errors", List.of());
        when(relationshipSourceRepository.findByScope(101L, "points-prd", "points-prd:test_neo:graph"))
                .thenReturn(null);

        useCase.record(101L, manifest, report, new RelationshipSyncRunContext("run-1", "trace-1"));

        ArgumentCaptor<RelationshipSourceEntity> sourceCaptor = ArgumentCaptor.forClass(RelationshipSourceEntity.class);
        verify(relationshipSourceRepository).insert(sourceCaptor.capture());
        String snapshot = sourceCaptor.getValue().getManifestJson();
        assertFalse(snapshot.contains("unexpected"));
        assertFalse(snapshot.contains("must-not-persist"));
        ArgumentCaptor<RelationshipSyncHistoryEntity> historyCaptor = ArgumentCaptor.forClass(RelationshipSyncHistoryEntity.class);
        verify(relationshipSyncHistoryRepository).insert(historyCaptor.capture());
        assertEquals("run-1", historyCaptor.getValue().getRunId());
        assertEquals("trace-1", historyCaptor.getValue().getTraceId());
    }

    @Test
    void shouldRerunOnlySourceBelongingToRequestedKnowledgeBase() {
        RelationshipSourceUseCase useCase = new RelationshipSourceUseCase(
                relationshipSourceRepository, relationshipSyncHistoryRepository, pythonServiceGateway);
        RelationshipSourceEntity source = new RelationshipSourceEntity();
        source.setId(500L);
        source.setKbId(102L);
        when(relationshipSourceRepository.findById(500L)).thenReturn(source);

        assertThrows(RuntimeException.class, () -> useCase.rerun(101L, 500L, false));

        verify(pythonServiceGateway, never()).syncRelationshipSource(any(), any(Boolean.class), any(RelationshipSyncRunContext.class));
    }

    @Test
    void shouldExposeOnlyWhitelistedSourceAndHistoryFields() {
        RelationshipSourceUseCase useCase = new RelationshipSourceUseCase(
                relationshipSourceRepository, relationshipSyncHistoryRepository, pythonServiceGateway);
        RelationshipSourceEntity source = new RelationshipSourceEntity();
        source.setId(500L);
        source.setKbId(101L);
        source.setSourceNamespace("points-prd");
        source.setSourceRef("points-prd:test_neo:graph");
        source.setVersion("v1");
        source.setStatus("success");
        source.setManifestJson("{\"mustNotExpose\":true}");
        RelationshipSyncHistoryEntity history = new RelationshipSyncHistoryEntity();
        history.setId(900L);
        history.setSourceId(500L);
        history.setSourceNamespace("points-prd");
        history.setSourceRef("points-prd:test_neo:graph");
        history.setVersion("v1");
        history.setOperationStatus("success");
        history.setErrorSummary("controlled error");
        Page<RelationshipSyncHistoryEntity> page = new Page<>(1, 20);
        page.setTotal(1);
        page.setRecords(List.of(history));
        when(relationshipSourceRepository.findByKbId(101L, "points-prd")).thenReturn(List.of(source));
        when(relationshipSyncHistoryRepository.selectPage(101L, "points-prd", 1, 20)).thenReturn(page);

        Map<String, Object> response = useCase.list(101L, "points-prd", 1, 20);

        Map<String, Object> sourceView = (Map<String, Object>) ((List<?>) response.get("sources")).get(0);
        PageVO<Map<String, Object>> historyPage = (PageVO<Map<String, Object>>) response.get("history");
        Map<String, Object> historyView = historyPage.getList().get(0);
        assertFalse(sourceView.containsKey("manifestJson"));
        assertFalse(sourceView.containsKey("mustNotExpose"));
        assertEquals("points-prd", sourceView.get("source_namespace"));
        assertEquals("controlled error", historyView.get("error_summary"));
        verify(relationshipSyncHistoryRepository).selectPage(101L, "points-prd", 1, 20);
    }

    @Test
    void shouldCapRelationshipHistoryPageSize() {
        RelationshipSourceUseCase useCase = new RelationshipSourceUseCase(
                relationshipSourceRepository, relationshipSyncHistoryRepository, pythonServiceGateway);
        Page<RelationshipSyncHistoryEntity> page = new Page<>(1, 100);
        when(relationshipSourceRepository.findByKbId(101L, null)).thenReturn(List.of());
        when(relationshipSyncHistoryRepository.selectPage(101L, null, 1, 100)).thenReturn(page);

        useCase.list(101L, null, 0, 1000);

        verify(relationshipSyncHistoryRepository).selectPage(101L, null, 1, 100);
    }

    @Test
    void shouldUseStoredSnapshotForRerunWithoutClientManifest() {
        RelationshipSourceUseCase useCase = new RelationshipSourceUseCase(
                relationshipSourceRepository, relationshipSyncHistoryRepository, pythonServiceGateway);
        RelationshipSourceEntity source = new RelationshipSourceEntity();
        source.setId(500L);
        source.setKbId(101L);
        source.setManifestJson("{\"schemaVersion\":\"1.0\",\"kbId\":\"101\",\"sourceNamespace\":\"points-prd\",\"sourceRef\":\"points-prd:test_neo:graph\",\"version\":\"v1\",\"entities\":[],\"relations\":[]}");
        Map<String, Object> report = Map.of("accepted", false, "errors", List.of("graph sync failed"));
        when(relationshipSourceRepository.findById(500L)).thenReturn(source);
        when(pythonServiceGateway.syncRelationshipSource(any(), any(Boolean.class), any(RelationshipSyncRunContext.class)))
                .thenReturn(report);
        when(relationshipSourceRepository.findByScope(anyLong(), anyString(), anyString())).thenReturn(source);

        Map<String, Object> actual = useCase.rerun(101L, 500L, false);

        assertEquals(false, actual.get("accepted"));
        assertEquals(List.of("graph sync failed"), actual.get("errors"));
        assertFalse(String.valueOf(actual.get("run_id")).isBlank());
        assertFalse(String.valueOf(actual.get("trace_id")).isBlank());
        verify(pythonServiceGateway).syncRelationshipSource(any(), any(Boolean.class), any(RelationshipSyncRunContext.class));
        verify(relationshipSyncHistoryRepository).insert(any());
    }
}
