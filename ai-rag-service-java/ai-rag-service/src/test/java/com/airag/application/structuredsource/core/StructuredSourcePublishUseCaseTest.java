package com.airag.application.structuredsource.core;

import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.application.structuredsource.model.StructuredSourceEntityProjection;
import com.airag.application.structuredsource.model.StructuredSourceIngestionProfile;
import com.airag.application.structuredsource.model.StructuredSourceProjection;
import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import com.airag.application.structuredsource.spi.StructuredSourceTemplate;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.AsyncTaskRefVO;
import com.airag.infrastructure.entity.StructuredSourceGrantEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationItemEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.infrastructure.repository.StructuredSourceGrantRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationItemRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StructuredSourcePublishUseCaseTest {

    @Mock
    private KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private RelationshipSourceUseCase relationshipSourceUseCase;
    @Mock
    private StructuredSourceGrantRepository grantRepository;
    @Mock
    private StructuredSourcePublicationIdempotencyService idempotencyService;
    @Mock
    private StructuredSourcePublicationRepository publicationRepository;
    @Mock
    private StructuredSourcePublicationItemRepository publicationItemRepository;

    @Test
    void shouldPersistPublicationMappingBeforeNotifyingDeferredTask() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        StructuredSourcePublicationEntity publication = publication();
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.NEW, publication));
        when(knowledgeItemWriteUseCase.createTextItem(any())).thenReturn(acceptedResult());
        when(pythonServiceGateway.syncRelationshipSource(any(), org.mockito.ArgumentMatchers.eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(Map.of("accepted", true, "unanchored_entities", 1));

        Map<String, Object> response = service().publish(command());

        ArgumentCaptor<CreateKnowledgeItemCommand> commandCaptor = ArgumentCaptor.forClass(CreateKnowledgeItemCommand.class);
        verify(knowledgeItemWriteUseCase).createTextItem(commandCaptor.capture());
        assertEquals(true, commandCaptor.getValue().isDeferTaskNotification());
        assertEquals("partial", response.get("publicationStatus"));
        assertEquals("accepted", response.get("bodyStatus"));
        assertEquals("synced", response.get("relationshipStatus"));
        assertEquals("pending", response.get("anchorStatus"));

        InOrder order = inOrder(publicationItemRepository, pythonServiceGateway);
        order.verify(publicationItemRepository).insert(any(StructuredSourcePublicationItemEntity.class));
        order.verify(pythonServiceGateway).notifyTask("structured-task-1");
    }

    @Test
    void shouldKeepBodyPublicationRecoverableWhenInitialRelationshipSyncFails() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        StructuredSourcePublicationEntity publication = publication();
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.NEW, publication));
        when(knowledgeItemWriteUseCase.createTextItem(any())).thenReturn(acceptedResult());
        doThrow(new IllegalStateException("graph unavailable"))
                .when(pythonServiceGateway).syncRelationshipSource(any(), org.mockito.ArgumentMatchers.eq(false), any(RelationshipSyncRunContext.class));

        Map<String, Object> response = service().publish(command());

        assertEquals("partial", response.get("publicationStatus"));
        assertEquals("accepted", response.get("bodyStatus"));
        assertEquals("failed", response.get("relationshipStatus"));
        assertEquals("failed", response.get("anchorStatus"));
        assertFalse(((Map<?, ?>) response.get("relationshipReport")).get("accepted").equals(true));
        assertNotNull(publication.getResponseJson());
        verify(publicationItemRepository).insert(any(StructuredSourcePublicationItemEntity.class));
        verify(pythonServiceGateway).notifyTask("structured-task-1");
        // 关系同步失败仍会记录一条受控失败历史（用于后续恢复），不阻断正文发布
        verify(relationshipSourceUseCase).record(anyLong(), any(), any(), any(RelationshipSyncRunContext.class));
    }

    @Test
    void shouldReplayCompletedPublicationWithoutCreatingAnotherItemOrTask() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        StructuredSourcePublicationEntity publication = publication();
        publication.setPublicationStatus("partial");
        publication.setResponseJson("{\"publicationId\":501,\"replayed\":false}");
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.DUPLICATE, publication));

        Map<String, Object> response = service().publish(command());

        assertEquals(501, ((Number) response.get("publicationId")).intValue());
        assertEquals(true, response.get("replayed"));
        verify(knowledgeItemWriteUseCase, never()).createTextItem(any());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
        verify(publicationItemRepository, never()).insert(any());
    }

    @Test
    void shouldRejectSameIdempotencyKeyBoundToDifferentRequestBeforeCreatingAnItem() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.CONFLICT, publication()));

        assertThrows(com.airag.common.exception.HttpStatusBizException.class,
                () -> service().publish(command()));

        verify(knowledgeItemWriteUseCase, never()).createTextItem(any());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
        verify(publicationItemRepository, never()).insert(any());
    }

    private StructuredSourcePublishUseCase service() {
        return new StructuredSourcePublishUseCase(grantRepository,
                new StructuredSourceTemplateRegistry(List.of(template())), new StructuredSourceScopeRefFactory(),
                new StructuredSourceItemAssembler(), knowledgeItemWriteUseCase, pythonServiceGateway,
                relationshipSourceUseCase, idempotencyService, publicationRepository, publicationItemRepository);
    }

    private StructuredSourceGrantEntity grant() {
        StructuredSourceGrantEntity grant = new StructuredSourceGrantEntity();
        grant.setSystemId("upstream");
        grant.setSourceType("structured_api");
        grant.setKbCode("architecture-kb");
        grant.setTemplateId("architecture");
        grant.setTemplateVersion("1");
        grant.setInputFormat("application/json");
        grant.setSourceNamespace("architecture");
        grant.setSourceRefPrefix("root/");
        grant.setEnabled(true);
        return grant;
    }

    private StructuredSourceTemplate template() {
        return new StructuredSourceTemplate() {
            @Override
            public StructuredSourceTemplateKey key() {
                return new StructuredSourceTemplateKey("architecture", "1", "application/json");
            }

            @Override
            public String sourceNamespace() {
                return "architecture";
            }

            @Override
            public StructuredSourceProjection project(StructuredSourcePublishContext context,
                                                       Map<String, Object> content) {
                return new StructuredSourceProjection(List.of(new StructuredSourceEntityProjection(
                        "component-1", "component", "Component 1", "# Component 1", "sha256:body",
                        Map.of())), List.of(), new StructuredSourceIngestionProfile("general", List.of(), Map.of()));
            }
        };
    }

    private StructuredSourcePublishCommand command() {
        StructuredSourcePublishCommand command = new StructuredSourcePublishCommand();
        command.setKbId(101L);
        command.setKbCode("architecture-kb");
        command.setSourceSystemId("upstream");
        command.setSourceType("structured_api");
        command.setSourceRef("root/source-1");
        command.setTemplateId("architecture");
        command.setTemplateVersion("1");
        command.setInputFormat("application/json");
        command.setIdempotencyKey("request-1");
        command.setContent(Map.of("name", "Component 1"));
        return command;
    }

    private StructuredSourcePublicationEntity publication() {
        StructuredSourcePublicationEntity publication = new StructuredSourcePublicationEntity();
        publication.setId(501L);
        publication.setPublicationStatus("processing");
        return publication;
    }

    private StructuredSourcePublicationRepository.ClaimResult claim(
            StructuredSourcePublicationRepository.ClaimStatus status, StructuredSourcePublicationEntity publication) {
        return new StructuredSourcePublicationRepository.ClaimResult(status, publication);
    }

    private AsyncOperationResultVO acceptedResult() {
        AsyncTaskRefVO task = new AsyncTaskRefVO();
        task.setTaskCode("structured-task-1");
        task.setTaskStatus("pending");
        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setResourceId(901L);
        result.setTask(task);
        return result;
    }
}
