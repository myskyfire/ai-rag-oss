package com.airag.infrastructure.scheduler;

import tools.jackson.databind.ObjectMapper;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.domain.retention.RetentionService;
import com.airag.infrastructure.entity.ReplicaCompensationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReplicaCompensationRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskCompensationSchedulerNeo4jCompensationTest {

    @Mock
    private TaskRepository taskRepository;
    @Mock
    private KnowledgeItemRepository itemRepository;
    @Mock
    private KnowledgeBaseRepository kbRepository;
    @Mock
    private IndexOutboxEventRepository outboxEventRepository;
    @Mock
    private PythonServiceGateway pythonGateway;
    @Mock
    private DataSourceRepository dataSourceRepository;
    @Mock
    private ReplicaCompensationRepository compensationRepository;
    @Mock
    private StructuredSourcePublicationRepository structuredSourcePublicationRepository;
    @Mock
    private RelationshipSourceUseCase relationshipSourceUseCase;
    @Mock
    private RetentionService retentionService;

    private TaskCompensationScheduler scheduler() {
        return new TaskCompensationScheduler(
            taskRepository, itemRepository, kbRepository, outboxEventRepository,
            pythonGateway, dataSourceRepository, compensationRepository,
            structuredSourcePublicationRepository, relationshipSourceUseCase,
            retentionService, new ObjectMapper());
    }

    private ReplicaCompensationEntity record(Long id, Long itemId, int retryCount, int maxRetryCount) {
        ReplicaCompensationEntity entity = new ReplicaCompensationEntity();
        entity.setId(id);
        entity.setItemId(itemId);
        entity.setRetryCount(retryCount);
        entity.setMaxRetryCount(maxRetryCount);
        return entity;
    }

    @Test
    void shouldMarkResolvedWhenReplaySucceeds() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(1);
        when(pythonGateway.deleteGraphByItem(100L)).thenReturn(Collections.emptyMap());

        scheduler().reconcileNeo4jCompensations();

        verify(compensationRepository).markResolved(1L);
        verify(compensationRepository, never()).markRetryable(anyLong(), anyString(), any(LocalDateTime.class));
        verify(compensationRepository, never()).markFailed(anyLong(), anyString());
    }

    @Test
    void shouldUseItemLevelReplayWhenChunkIdsAreItemPlaceholder() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        entity.setChunkIds("[\"item:100\"]");
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(1);
        when(pythonGateway.deleteGraphByItem(100L)).thenReturn(Collections.emptyMap());

        scheduler().reconcileNeo4jCompensations();

        verify(pythonGateway).deleteGraphByItem(100L);
        verify(pythonGateway, never()).deleteGraphByChunkIds(any());
        verify(compensationRepository).markResolved(1L);
    }

    @Test
    void shouldUseChunkLevelReplayWhenChunkIdsAreRealChunks() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        entity.setChunkIds("[\"chunk-1\",\"chunk-2\"]");
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(1);
        when(pythonGateway.deleteGraphByChunkIds(List.of("chunk-1", "chunk-2")))
            .thenReturn(Collections.emptyMap());

        scheduler().reconcileNeo4jCompensations();

        verify(pythonGateway).deleteGraphByChunkIds(List.of("chunk-1", "chunk-2"));
        verify(pythonGateway, never()).deleteGraphByItem(anyLong());
        verify(compensationRepository).markResolved(1L);
    }

    @Test
    void shouldMarkRetryableWhenReplayFailsWithinLimit() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(1);
        doThrow(new IllegalStateException("neo4j down")).when(pythonGateway).deleteGraphByItem(100L);

        scheduler().reconcileNeo4jCompensations();

        verify(compensationRepository).markRetryable(eq(1L), anyString(), any(LocalDateTime.class));
        verify(compensationRepository, never()).markFailed(anyLong(), anyString());
        verify(compensationRepository, never()).markResolved(anyLong());
    }

    @Test
    void shouldMarkFailedWhenRetryLimitExhausted() {
        ReplicaCompensationEntity entity = record(1L, 100L, 2, 3);
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(1);
        doThrow(new IllegalStateException("neo4j down")).when(pythonGateway).deleteGraphByItem(100L);

        scheduler().reconcileNeo4jCompensations();

        verify(compensationRepository).markFailed(1L, "neo4j down");
        verify(compensationRepository, never()).markRetryable(anyLong(), anyString(), any(LocalDateTime.class));
        verify(compensationRepository, never()).markResolved(anyLong());
    }

    @Test
    void shouldSkipWhenAnotherInstanceAlreadyClaimed() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));
        when(compensationRepository.markProcessing(1L)).thenReturn(0);

        scheduler().reconcileNeo4jCompensations();

        verify(pythonGateway, never()).deleteGraphByItem(anyLong());
        verify(compensationRepository, never()).markResolved(anyLong());
        verify(compensationRepository, never()).markRetryable(anyLong(), anyString(), any(LocalDateTime.class));
        verify(compensationRepository, never()).markFailed(anyLong(), anyString());
    }

    @Test
    void shouldMarkFailedWhenChunkIdsJsonIsMalformed() {
        ReplicaCompensationEntity entity = record(1L, 100L, 0, 3);
        entity.setChunkIds("{not-valid-json");
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(List.of(entity));

        scheduler().reconcileNeo4jCompensations();

        verify(compensationRepository).markFailed(1L, "chunk_ids JSON 解析失败，需人工处理");
        verify(compensationRepository, never()).markProcessing(anyLong());
        verify(pythonGateway, never()).deleteGraphByItem(anyLong());
        verify(pythonGateway, never()).deleteGraphByChunkIds(any());
    }

    @Test
    void shouldReanchorOnlyAfterPublicationBodiesComplete() {
        StructuredSourcePublicationEntity publication = structuredPublication(7L, "synced", 0);
        when(structuredSourcePublicationRepository.findGraphRecoveryCandidates(any(LocalDateTime.class), eq(20)))
                .thenReturn(List.of(publication));
        when(structuredSourcePublicationRepository.claimGraphRecoveryLease(eq(7L), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(true);
        when(pythonGateway.reanchorRelationshipSource(any())).thenReturn(anchorReport(true, 0));

        scheduler().reconcileStructuredSourceAnchors();

        verify(pythonGateway).reanchorRelationshipSource(any());
        verify(pythonGateway, never()).syncRelationshipSource(any(), any(Boolean.class), any(RelationshipSyncRunContext.class));
        verify(relationshipSourceUseCase, never()).record(anyLong(), any(), any(), any(RelationshipSyncRunContext.class));
        verify(structuredSourcePublicationRepository).update(publication);
        org.junit.jupiter.api.Assertions.assertEquals("synced", publication.getAnchorStatus());
        org.junit.jupiter.api.Assertions.assertEquals("accepted", publication.getPublicationStatus());
        org.junit.jupiter.api.Assertions.assertNull(publication.getGraphNextRetryAt());
    }

    @Test
    void shouldRetryPartialAnchorRecoveryWithBoundedBackoff() {
        StructuredSourcePublicationEntity publication = structuredPublication(7L, "synced", 0);
        when(structuredSourcePublicationRepository.findGraphRecoveryCandidates(any(LocalDateTime.class), eq(20)))
                .thenReturn(List.of(publication));
        when(structuredSourcePublicationRepository.claimGraphRecoveryLease(eq(7L), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(true);
        when(pythonGateway.reanchorRelationshipSource(any())).thenReturn(anchorReport(true, 1));

        scheduler().reconcileStructuredSourceAnchors();

        verify(structuredSourcePublicationRepository).update(publication);
        org.junit.jupiter.api.Assertions.assertEquals("partial", publication.getAnchorStatus());
        org.junit.jupiter.api.Assertions.assertEquals(1, publication.getGraphRetryCount());
        org.junit.jupiter.api.Assertions.assertNotNull(publication.getGraphNextRetryAt());
    }

    @Test
    void shouldReplayFullManifestWhenInitialRelationshipSyncFailed() {
        StructuredSourcePublicationEntity publication = structuredPublication(7L, "failed", 0);
        when(structuredSourcePublicationRepository.findGraphRecoveryCandidates(any(LocalDateTime.class), eq(20)))
                .thenReturn(List.of(publication));
        when(structuredSourcePublicationRepository.claimGraphRecoveryLease(eq(7L), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(true);
        when(pythonGateway.syncRelationshipSource(any(), eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(anchorReport(true, 0));

        scheduler().reconcileStructuredSourceAnchors();

        verify(pythonGateway).syncRelationshipSource(any(), eq(false), any(RelationshipSyncRunContext.class));
        verify(pythonGateway, never()).reanchorRelationshipSource(any());
        org.junit.jupiter.api.Assertions.assertEquals("synced", publication.getRelationshipStatus());
        org.junit.jupiter.api.Assertions.assertEquals("synced", publication.getAnchorStatus());
    }

    @Test
    void shouldStopAnchorRecoveryAfterRetryLimit() {
        StructuredSourcePublicationEntity publication = structuredPublication(7L, "synced", 2);
        when(structuredSourcePublicationRepository.findGraphRecoveryCandidates(any(LocalDateTime.class), eq(20)))
                .thenReturn(List.of(publication));
        when(structuredSourcePublicationRepository.claimGraphRecoveryLease(eq(7L), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(true);
        when(pythonGateway.reanchorRelationshipSource(any())).thenReturn(anchorReport(true, 1));

        scheduler().reconcileStructuredSourceAnchors();

        org.junit.jupiter.api.Assertions.assertEquals("failed", publication.getAnchorStatus());
        org.junit.jupiter.api.Assertions.assertEquals("partial", publication.getPublicationStatus());
        org.junit.jupiter.api.Assertions.assertNull(publication.getGraphNextRetryAt());
    }

    private StructuredSourcePublicationEntity structuredPublication(Long id, String relationshipStatus, int retryCount) {
        StructuredSourcePublicationEntity publication = new StructuredSourcePublicationEntity();
        publication.setId(id);
        publication.setKbId(101L);
        publication.setManifestJson("{\"kbId\":\"101\"}");
        publication.setRelationshipStatus(relationshipStatus);
        publication.setAnchorStatus("pending");
        publication.setGraphRetryCount(retryCount);
        return publication;
    }

    private Map<String, Object> anchorReport(boolean accepted, int unanchored) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("accepted", accepted);
        report.put("unanchored_entities", unanchored);
        report.put("errors", List.of());
        return report;
    }

    @Test
    void shouldReclaimStaleProcessingBeforeScan() {
        when(compensationRepository.reclaimStaleProcessing(eq("neo4j"), any(LocalDateTime.class)))
            .thenReturn(2);
        when(compensationRepository.findPendingByType("neo4j", 50)).thenReturn(Collections.emptyList());

        scheduler().reconcileNeo4jCompensations();

        verify(compensationRepository).reclaimStaleProcessing(eq("neo4j"), any(LocalDateTime.class));
    }
}
