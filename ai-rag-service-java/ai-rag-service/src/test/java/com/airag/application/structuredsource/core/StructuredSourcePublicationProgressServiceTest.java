package com.airag.application.structuredsource.core;

import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationItemEntity;
import com.airag.infrastructure.repository.StructuredSourcePublicationItemRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StructuredSourcePublicationProgressServiceTest {

    @Mock
    private StructuredSourcePublicationRepository publicationRepository;
    @Mock
    private StructuredSourcePublicationItemRepository publicationItemRepository;

    @Test
    void shouldIgnoreOrdinaryTaskCallbacks() {
        when(publicationItemRepository.findByTaskCode("ordinary-task")).thenReturn(List.of());

        service().recordTaskOutcome("ordinary-task", "success");

        verify(publicationItemRepository, never()).updateTaskStatus("ordinary-task", "success", "completed");
        verify(publicationRepository, never()).findById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void shouldScheduleAnchorRecoveryOnlyWhenAllBodiesComplete() {
        StructuredSourcePublicationItemEntity mapped = publicationItem(1L);
        StructuredSourcePublicationEntity publication = publication(1L, "pending");
        when(publicationItemRepository.findByTaskCode("task-1")).thenReturn(List.of(mapped));
        when(publicationRepository.findById(1L)).thenReturn(publication);
        when(publicationItemRepository.findByPublicationId(1L)).thenReturn(List.of(
                publicationItem(1L, "completed"), publicationItem(1L, "completed")));

        service().recordTaskOutcome("task-1", "success");

        verify(publicationItemRepository).updateTaskStatus("task-1", "success", "completed");
        verify(publicationRepository).update(publication);
        org.junit.jupiter.api.Assertions.assertEquals("completed", publication.getBodyStatus());
        org.junit.jupiter.api.Assertions.assertEquals("pending", publication.getAnchorStatus());
        org.junit.jupiter.api.Assertions.assertEquals("partial", publication.getPublicationStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(publication.getGraphNextRetryAt());
    }

    @Test
    void shouldKeepNonterminalTaskStatusPending() {
        StructuredSourcePublicationItemEntity mapped = publicationItem(1L);
        when(publicationItemRepository.findByTaskCode("task-1")).thenReturn(List.of(mapped));
        when(publicationRepository.findById(1L)).thenReturn(publication(1L, "pending"));
        when(publicationItemRepository.findByPublicationId(1L)).thenReturn(List.of(publicationItem(1L, "pending")));

        service().recordTaskOutcome("task-1", "processing");

        verify(publicationItemRepository).updateTaskStatus("task-1", "processing", "pending");
        verify(publicationRepository, never()).update(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldNotScheduleRecoveryWhenAnyBodyFails() {
        StructuredSourcePublicationItemEntity mapped = publicationItem(1L);
        StructuredSourcePublicationEntity publication = publication(1L, "pending");
        when(publicationItemRepository.findByTaskCode("task-1")).thenReturn(List.of(mapped));
        when(publicationRepository.findById(1L)).thenReturn(publication);
        when(publicationItemRepository.findByPublicationId(1L)).thenReturn(List.of(
                publicationItem(1L, "completed"), publicationItem(1L, "failed")));

        service().recordTaskOutcome("task-1", "failed");

        verify(publicationItemRepository).updateTaskStatus("task-1", "failed", "failed");
        verify(publicationRepository).update(publication);
        org.junit.jupiter.api.Assertions.assertEquals("partial", publication.getBodyStatus());
        org.junit.jupiter.api.Assertions.assertEquals("partial", publication.getPublicationStatus());
        org.junit.jupiter.api.Assertions.assertNull(publication.getGraphNextRetryAt());
    }

    private StructuredSourcePublicationProgressService service() {
        return new StructuredSourcePublicationProgressService(publicationRepository, publicationItemRepository);
    }

    private StructuredSourcePublicationEntity publication(Long id, String anchorStatus) {
        StructuredSourcePublicationEntity entity = new StructuredSourcePublicationEntity();
        entity.setId(id);
        entity.setAnchorStatus(anchorStatus);
        entity.setRelationshipStatus("synced");
        return entity;
    }

    private StructuredSourcePublicationItemEntity publicationItem(Long publicationId) {
        return publicationItem(publicationId, "pending");
    }

    private StructuredSourcePublicationItemEntity publicationItem(Long publicationId, String bodyStatus) {
        StructuredSourcePublicationItemEntity item = new StructuredSourcePublicationItemEntity();
        item.setPublicationId(publicationId);
        item.setBodyStatus(bodyStatus);
        return item;
    }
}
