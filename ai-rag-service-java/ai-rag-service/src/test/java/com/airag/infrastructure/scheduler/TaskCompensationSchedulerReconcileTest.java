package com.airag.infrastructure.scheduler;

import tools.jackson.databind.ObjectMapper;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.domain.retention.RetentionService;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReplicaCompensationRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 一致性巡检调度器单测：id 游标轮转 + 漂移条目创建 reindex。
 */
@ExtendWith(MockitoExtension.class)
class TaskCompensationSchedulerReconcileTest {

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

    private TaskCompensationScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new TaskCompensationScheduler(
            taskRepository, itemRepository, kbRepository, outboxEventRepository,
            pythonGateway, dataSourceRepository, compensationRepository,
            structuredSourcePublicationRepository, relationshipSourceUseCase,
            retentionService, new ObjectMapper());
        ReflectionTestUtils.setField(scheduler, "reconcileEnabled", true);
    }

    private KnowledgeItemEntity item(long id) {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(id);
        entity.setKbId(100L);
        entity.setFileId(200L);
        return entity;
    }

    @Test
    void shouldRotateCursorByItemIdAndResetWhenReachingEnd() {
        when(itemRepository.findItemsNeedingReconcileAfter(isNull(), eq(50)))
            .thenReturn(List.of(item(10L)));
        when(itemRepository.findItemsNeedingReconcileAfter(eq(10L), eq(50)))
            .thenReturn(List.of(item(20L)));
        when(itemRepository.findItemsNeedingReconcileAfter(eq(20L), eq(50)))
            .thenReturn(List.of());
        when(pythonGateway.reconcileSingleItem(anyLong()))
            .thenReturn(Map.of("consistent", true));

        scheduler().reconcilationCheck();   // 第一轮：从头部开始，扫到 id=10
        scheduler().reconcilationCheck();   // 第二轮：从 10 之后继续，扫到 id=20
        scheduler().reconcilationCheck();   // 第三轮：20 之后为空，游标重置
        scheduler().reconcilationCheck();   // 第四轮：重新从头部开始，扫到 id=10

        verify(itemRepository, times(2)).findItemsNeedingReconcileAfter(isNull(), eq(50));
        verify(itemRepository, times(1)).findItemsNeedingReconcileAfter(eq(10L), eq(50));
        verify(itemRepository, times(1)).findItemsNeedingReconcileAfter(eq(20L), eq(50));
        verify(pythonGateway, times(2)).reconcileSingleItem(10L);
        verify(pythonGateway, times(1)).reconcileSingleItem(20L);
    }

    @Test
    void shouldCreateReindexTaskForDriftedItem() {
        when(itemRepository.findItemsNeedingReconcileAfter(isNull(), eq(50)))
            .thenReturn(List.of(item(30L)));
        when(pythonGateway.reconcileSingleItem(30L)).thenReturn(Map.of(
            "consistent", false,
            "mysql_chunks", 3,
            "opensearch_docs", 3,
            "qdrant_points", 2,
            "set_level_checked", true,
            "missing_in_vector", List.of("c2")
        ));
        when(taskRepository.hasActiveTaskForItem(30L)).thenReturn(false);
        when(itemRepository.findById(30L)).thenReturn(item(30L));
        when(kbRepository.getConfigSnapshot(100L)).thenReturn("{}");
        TaskEntity task = new TaskEntity();
        task.setId(1L);
        task.setTaskCode("TC-RECONCILE-30");
        when(taskRepository.createReindexTask(30L, 200L, 100L, "{}")).thenReturn(task);

        scheduler().reconcilationCheck();

        verify(taskRepository).createReindexTask(30L, 200L, 100L, "{}");
        verify(pythonGateway).notifyTask("TC-RECONCILE-30");
    }

    @Test
    void shouldSkipDriftedItemWhenActiveTaskExists() {
        when(itemRepository.findItemsNeedingReconcileAfter(isNull(), eq(50)))
            .thenReturn(List.of(item(40L)));
        when(pythonGateway.reconcileSingleItem(40L)).thenReturn(Map.of("consistent", false));
        when(taskRepository.hasActiveTaskForItem(40L)).thenReturn(true);

        scheduler().reconcilationCheck();

        verify(taskRepository, never()).createReindexTask(anyLong(), anyLong(), anyLong(), org.mockito.ArgumentMatchers.anyString());
        verify(pythonGateway, never()).notifyTask(org.mockito.ArgumentMatchers.anyString());
    }

    private TaskCompensationScheduler scheduler() {
        return scheduler;
    }
}