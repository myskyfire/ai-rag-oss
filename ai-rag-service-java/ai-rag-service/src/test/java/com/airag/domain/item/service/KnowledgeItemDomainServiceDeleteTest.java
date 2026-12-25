package com.airag.domain.item.service;

import com.airag.common.exception.BizException;
import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.quota.QuotaService;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.domain.preset.PresetRegistry;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ModelRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeItemDomainServiceDeleteTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private IndexOutboxEventRepository outboxEventRepository;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private ObjectStorage objectStorage;
    @Mock
    private PresetRegistry presetRegistry;
    @Mock
    private PythonServiceProperties pythonServiceProperties;
    @Mock
    private ApiKeyResolver apiKeyResolver;
    @Mock
    private ModelRepository modelRepository;
    @Mock
    private AclVersionService aclVersionService;
    @Mock
    private QuotaService quotaService;

    @Test
    void shouldRejectChunkDeleteWhenChunkBelongsToDifferentItem() {
        ItemChunkEntity chunk = chunk(100L, 2L, "vec-1", "chunk-1");
        when(knowledgeItemRepository.findChunkById(100L)).thenReturn(chunk);

        BizException ex = assertThrows(BizException.class, () -> service().deleteChunk(1L, 100L));

        assertEquals("403", ex.getCode());
        verify(knowledgeItemRepository, never()).softDeleteChunk(any(), any());
        verify(taskRepository, never()).createDeleteIndexTask(any(), any(), any(), any());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldReturnNotFoundWhenChunkMissing() {
        when(knowledgeItemRepository.findChunkById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service().deleteChunk(1L, 404L));

        assertEquals("404", ex.getCode());
        verify(knowledgeItemRepository, never()).softDeleteChunk(any(), any());
        verify(taskRepository, never()).createDeleteIndexTask(any(), any(), any(), any());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldPassRealChunkIdForGraphDeletionNotVectorId() {
        ItemChunkEntity chunk = chunk(100L, 1L, "vec-1", "chunk-1");
        when(knowledgeItemRepository.findChunkById(100L)).thenReturn(chunk);
        when(knowledgeItemRepository.softDeleteChunk(1L, 100L)).thenReturn(1);
        TaskEntity task = new TaskEntity();
        task.setId(700L);
        task.setTaskCode("delete_index-1-123");
        task.setTaskType(TaskType.DELETE_INDEX);
        task.setTaskStatus(TaskStatus.PENDING);
        when(taskRepository.createDeleteIndexTask(eq(1L), eq(null), eq(List.of("vec-1")), eq(List.of("chunk-1"))))
                .thenReturn(task);

        service().deleteChunk(1L, 100L);

        ArgumentCaptor<List<String>> chunkIdsCaptor = ArgumentCaptor.forClass(List.class);
        verify(taskRepository).createDeleteIndexTask(eq(1L), eq(null), eq(List.of("vec-1")), chunkIdsCaptor.capture());
        assertEquals(List.of("chunk-1"), chunkIdsCaptor.getValue());
        verify(pythonServiceGateway).notifyTask("delete_index-1-123");
    }

    @Test
    void shouldFallbackToVectorIdWhenChunkIdMissingForHistoricalData() {
        ItemChunkEntity chunk = chunk(100L, 1L, "vec-1", null);
        when(knowledgeItemRepository.findChunkById(100L)).thenReturn(chunk);
        when(knowledgeItemRepository.softDeleteChunk(1L, 100L)).thenReturn(1);
        TaskEntity task = new TaskEntity();
        task.setId(700L);
        task.setTaskCode("delete_index-1-123");
        task.setTaskType(TaskType.DELETE_INDEX);
        task.setTaskStatus(TaskStatus.PENDING);
        when(taskRepository.createDeleteIndexTask(eq(1L), eq(null), eq(List.of("vec-1")), eq(List.of("vec-1"))))
                .thenReturn(task);

        service().deleteChunk(1L, 100L);

        ArgumentCaptor<List<String>> chunkIdsCaptor = ArgumentCaptor.forClass(List.class);
        verify(taskRepository).createDeleteIndexTask(eq(1L), eq(null), eq(List.of("vec-1")), chunkIdsCaptor.capture());
        assertEquals(List.of("vec-1"), chunkIdsCaptor.getValue());
    }

    @Test
    void cleanupCallbackShouldNotReviveDeletedItemStatus() {
        TaskEntity task = new TaskEntity();
        task.setId(700L);
        task.setTaskCode("TASK_DEL_1_ABCD1234");
        task.setTaskType(TaskType.CLEANUP);
        task.setTaskStatus(TaskStatus.SUCCESS);
        task.setItemId(1L);
        when(taskRepository.updateTaskResult(eq("TASK_DEL_1_ABCD1234"), eq(TaskStatus.SUCCESS), any()))
                .thenReturn(task);

        com.airag.domain.item.dto.TaskCallbackCommand command = new com.airag.domain.item.dto.TaskCallbackCommand();
        command.setTaskCode("TASK_DEL_1_ABCD1234");
        command.setTaskStatus("success");

        service().acceptTaskCallback(command);

        // 清理任务完成不能把已软删条目的 status 刷回 active
        verify(knowledgeItemRepository, never()).updateStatuses(any(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void shouldReconcileExternalOrphanViaDeleteItemCleanup() {
        KnowledgeItemEntity orphan = new KnowledgeItemEntity();
        orphan.setId(9001L);
        orphan.setKbId(101L);
        orphan.setTitle("已删除的外部条目");
        orphan.setSourceRef("feishu:doc:gone");
        orphan.setFileId(5L);
        when(knowledgeItemRepository.findByKbIdAndSourceType(101L, "feishu"))
                .thenReturn(List.of(orphan));
        when(knowledgeItemRepository.findById(9001L)).thenReturn(orphan);

        List<Long> deleted = service().reconcileExternalItems(101L, SourceType.FEISHU, Set.of("feishu:doc:alive"));

        assertEquals(List.of(9001L), deleted);
        verify(knowledgeItemRepository).softDelete(9001L);
        verify(taskRepository).saveTask(anyString(), eq(TaskType.CLEANUP), eq(TaskStatus.PENDING),
                eq(9001L), eq(5L), eq(SourceType.UPLOAD));
        verify(pythonServiceGateway).notifyTask(anyString());
    }

    private ItemChunkEntity chunk(Long id, Long itemId, String vectorId, String chunkId) {
        ItemChunkEntity chunk = new ItemChunkEntity();
        chunk.setId(id);
        chunk.setItemId(itemId);
        chunk.setVectorId(vectorId);
        chunk.setChunkId(chunkId);
        return chunk;
    }

    private KnowledgeItemDomainService service() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setMultimodal(new PythonServiceProperties.MultimodalConfig());
        properties.setMultimodalEmbedding(new PythonServiceProperties.MultimodalEmbeddingConfig());
        return new KnowledgeItemDomainService(
                knowledgeBaseRepository,
                knowledgeItemRepository,
                taskRepository,
                outboxEventRepository,
                pythonServiceGateway,
                objectStorage,
                presetRegistry,
                properties,
                apiKeyResolver,
                modelRepository,
                aclVersionService,
                quotaService,
                reviewPolicyServiceWithDefaultStatus(),
                org.mockito.Mockito.mock(com.airag.infrastructure.repository.ReviewAuditRepository.class));
    }
    /** 既有测试缺口：审批服务 mock 未 stub 初始态会导致 resolveReviewStatus NPE。 */
    private static com.airag.domain.review.TeamReviewPolicyService reviewPolicyServiceWithDefaultStatus() {
        com.airag.domain.review.TeamReviewPolicyService service =
                org.mockito.Mockito.mock(com.airag.domain.review.TeamReviewPolicyService.class);
        org.mockito.Mockito.lenient().when(service.resolveInitialStatus(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.airag.domain.review.TeamReviewPolicyService.InitialStatus("published", false, null));
        return service;
    }

}
