package com.airag.application.item;

import com.airag.application.structuredsource.core.StructuredSourcePublicationProgressService;
import com.airag.application.tag.AutoTagUseCase;
import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeItemTaskCallbackUseCaseTest {

    @Mock
    private KnowledgeItemDomainService knowledgeItemDomainService;
    @Mock
    private StructuredSourcePublicationProgressService publicationProgressService;
    @Mock
    private SourceSyncRunRepository sourceSyncRunRepository;
    @Mock
    private DocumentSummaryUseCase documentSummaryUseCase;
    @Mock
    private AutoTagUseCase autoTagUseCase;
    @Mock
    private FaqQuestionUseCase faqQuestionUseCase;
    @Mock
    private WebhookEventPublisher webhookEventPublisher;

    @Test
    void shouldProjectStructuredPublicationOnlyAfterNormalCallbackPersists() {
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setTaskCode("callback-task");
        command.setTaskStatus("processing");
        TaskDetailVO result = new TaskDetailVO();
        result.setTaskCode("persisted-task");
        result.setTaskStatus("success");
        when(knowledgeItemDomainService.acceptTaskCallback(command)).thenReturn(result);

        TaskDetailVO actual = service().accept(command);

        assertSame(result, actual);
        InOrder inOrder = inOrder(knowledgeItemDomainService, publicationProgressService);
        inOrder.verify(knowledgeItemDomainService).acceptTaskCallback(command);
        inOrder.verify(publicationProgressService).recordTaskOutcome("persisted-task", "success");
    }

    @Test
    void shouldProjectSanitizedSourceSyncCompletionAfterPersistingTaskCallback() {
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setTaskCode("sync-task");
        command.setTaskStatus("success");
        command.setDetail(Map.of(
                "schemaVersion", "v1", "totalItems", 4, "syncedCount", 3,
                "createdCount", 1, "updatedCount", 1, "unchangedCount", 1,
                "failedCount", 1, "followupTasks", List.of("parse", "chunk"),
                "credentialCipher", "must-not-persist"));
        TaskDetailVO result = new TaskDetailVO();
        result.setTaskCode("sync-task");
        result.setTaskStatus("success");
        when(knowledgeItemDomainService.acceptTaskCallback(command)).thenReturn(result);

        service().accept(command);

        InOrder inOrder = inOrder(knowledgeItemDomainService, publicationProgressService, sourceSyncRunRepository);
        inOrder.verify(knowledgeItemDomainService).acceptTaskCallback(command);
        inOrder.verify(publicationProgressService).recordTaskOutcome("sync-task", "success");
        inOrder.verify(sourceSyncRunRepository).complete(org.mockito.ArgumentMatchers.eq("sync-task"),
                argThat(summary -> summary.getTotalItems() == 4
                        && summary.getSyncedCount() == 3
                        && summary.getCreatedCount() == 1
                        && summary.getUpdatedCount() == 1
                        && summary.getUnchangedCount() == 1
                        && summary.getDeletedCount() == 0
                        && summary.getFailedCount() == 1
                        && summary.getFollowupTaskCount() == 2
                        && !summary.getResultSummaryJson().contains("acl_refresh")
                        && !summary.getResultSummaryJson().contains("credentialCipher")),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldMapAclRefreshCountsToExistingSourceSyncRunProgressFields() {
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setTaskCode("acl-task");
        command.setTaskStatus("success");
        command.setDetail(Map.of(
                "schemaVersion", "v1", "operation", "acl_refresh", "phase", "completed",
                "totalItems", 7, "refreshedCount", 2, "unchangedCount", 4, "failedCount", 1,
                "refreshedRefs", List.of("doc-1", "doc-2"),
                "credentialCipher", "must-not-persist"));
        TaskDetailVO result = new TaskDetailVO();
        result.setTaskCode("acl-task");
        result.setTaskStatus("success");
        when(knowledgeItemDomainService.acceptTaskCallback(command)).thenReturn(result);

        service().accept(command);

        verify(sourceSyncRunRepository).complete(org.mockito.ArgumentMatchers.eq("acl-task"),
                argThat(summary -> summary.getTotalItems() == 7
                        && summary.getSyncedCount() == 6
                        && summary.getCreatedCount() == 0
                        && summary.getUpdatedCount() == 2
                        && summary.getUnchangedCount() == 4
                        && summary.getDeletedCount() == 0
                        && summary.getFailedCount() == 1
                        && summary.getFollowupTaskCount() == 0
                        && summary.getResultSummaryJson().contains("\"operation\":\"acl_refresh\"")
                        && summary.getResultSummaryJson().contains("\"refreshedCount\":2")
                        && !summary.getResultSummaryJson().contains("refreshedRefs")
                        && !summary.getResultSummaryJson().contains("credentialCipher")),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldProjectBoundedProgressWithoutAllowingInvalidPercentage() {
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setTaskCode("sync-task");
        command.setTaskStatus("processing");
        command.setDetail(Map.of("phase", "persist", "progressPercent", 180, "totalItems", 2));
        TaskDetailVO result = new TaskDetailVO();
        result.setTaskCode("sync-task");
        result.setTaskStatus("processing");
        when(knowledgeItemDomainService.acceptTaskCallback(command)).thenReturn(result);

        service().accept(command);

        verify(sourceSyncRunRepository).recordProgress(org.mockito.ArgumentMatchers.eq("sync-task"),
                org.mockito.ArgumentMatchers.eq("persist"), org.mockito.ArgumentMatchers.eq(100),
                org.mockito.ArgumentMatchers.eq(2), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldProjectOnlyControlledSourceSyncFailureDetail() {
        TaskCallbackCommand command = new TaskCallbackCommand();
        command.setTaskCode("sync-task");
        command.setTaskStatus("failed");
        command.setDetail(Map.of("errorCode", "feishu_fetch_failed", "errorSummary", "受控失败摘要",
                "credentialCipher", "should-not-be-persisted"));
        TaskDetailVO result = new TaskDetailVO();
        result.setTaskCode("sync-task");
        result.setTaskStatus("failed");
        when(knowledgeItemDomainService.acceptTaskCallback(command)).thenReturn(result);

        service().accept(command);

        verify(sourceSyncRunRepository).fail(org.mockito.ArgumentMatchers.eq("sync-task"),
                org.mockito.ArgumentMatchers.eq("feishu_fetch_failed"),
                org.mockito.ArgumentMatchers.eq("受控失败摘要"),
                argThat(summary -> !summary.contains("credentialCipher")),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldLeaveOrdinaryTaskRetryOnTheExistingPath() {
        TaskDetailVO result = new TaskDetailVO();
        when(knowledgeItemDomainService.retryTask("ordinary-task")).thenReturn(result);

        assertSame(result, service().retry("ordinary-task"));

        verify(knowledgeItemDomainService).retryTask("ordinary-task");
    }

    private KnowledgeItemTaskCallbackUseCase service() {
        return new KnowledgeItemTaskCallbackUseCase(
                knowledgeItemDomainService, publicationProgressService, sourceSyncRunRepository,
                documentSummaryUseCase, autoTagUseCase, faqQuestionUseCase, webhookEventPublisher);
    }
}
