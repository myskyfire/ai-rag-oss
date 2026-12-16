package com.airag.domain.task.service;

import com.airag.common.exception.BizException;
import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.TaskRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskDomainServiceTest {

    @Mock
    private TaskRepository taskRepository;
    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;
    @Mock
    private SourceSyncRunRepository sourceSyncRunRepository;
    @Mock
    private TaskStageRepository taskStageRepository;

    @BeforeEach
    void stageDefaults() {
        // Mockito 对 Integer 默认返回 0，这里显式返回 null 以走状态回退分支（保持旧断言语义）
        org.mockito.Mockito.lenient().when(taskStageRepository.currentOverallProgress(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(null);
    }

    @Test
    void shouldMapTaskDetailAndRejectMissingTasks() {
        TaskEntity task = task(1L, "TASK_PARSE_1", 101L, TaskType.PARSE, TaskStatus.PROCESSING);
        when(taskRepository.findById(1L)).thenReturn(task);
        when(taskRepository.findByCode("TASK_PARSE_1")).thenReturn(task);
        when(taskRepository.findById(404L)).thenReturn(null);
        when(taskRepository.findByCode("UNKNOWN")).thenReturn(null);

        TaskDomainService service = service();
        TaskDetailVO byId = service.getTaskDetail(1L);
        TaskDetailVO byCode = service.getByCode("TASK_PARSE_1");

        assertEquals(1L, byId.getTaskId());
        assertEquals("TASK_PARSE_1", byId.getTaskCode());
        assertEquals("parse", byId.getTaskType());
        assertEquals("processing", byId.getTaskStatus());
        assertEquals(101L, byId.getItemId());
        assertEquals("api_push", byCode.getSourceType());
        assertThrows(BizException.class, () -> service.getTaskDetail(404L));
        assertThrows(BizException.class, () -> service.getByCode("UNKNOWN"));
    }

    @Test
    void shouldMapDetailsForItemWithoutConsultingKnowledgeItemTitles() {
        TaskEntity parse = task(1L, "TASK_PARSE_1", 101L, TaskType.PARSE, TaskStatus.SUCCESS);
        TaskEntity index = task(2L, "TASK_INDEX_1", 101L, TaskType.INDEX, TaskStatus.PENDING);
        when(taskRepository.findByItemId(101L)).thenReturn(List.of(parse, index));

        List<TaskDetailVO> details = service().listDetails(101L);

        assertEquals(2, details.size());
        assertEquals("success", details.get(0).getTaskStatus());
        assertEquals("pending", details.get(1).getTaskStatus());
        verify(knowledgeItemRepository, never()).findById(101L);
    }

    @Test
    void shouldEnrichDistinctItemTitlesAndIsolateLookupFailure() {
        TaskEntity first = task(1L, "TASK_PARSE_1", 101L, TaskType.PARSE, TaskStatus.SUCCESS);
        TaskEntity duplicateItem = task(2L, "TASK_INDEX_1", 101L, TaskType.INDEX, TaskStatus.PROCESSING);
        TaskEntity unavailableItem = task(3L, "TASK_PARSE_2", 202L, TaskType.PARSE, TaskStatus.PENDING);
        TaskEntity noItem = task(4L, "TASK_SYSTEM", null, TaskType.INDEX, TaskStatus.PENDING);
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setTitle("积分规则");
        when(taskRepository.findLatest()).thenReturn(List.of(first, duplicateItem, unavailableItem, noItem));
        when(knowledgeItemRepository.findById(101L)).thenReturn(item);
        when(knowledgeItemRepository.findById(202L)).thenThrow(new RuntimeException("数据库瞬时异常"));

        List<TaskSummaryVO> summaries = service().listSummaries();

        assertEquals(4, summaries.size());
        TaskSummaryVO firstItemSummary = summaries.stream()
                .filter(summary -> "TASK_PARSE_1".equals(summary.getTaskCode()))
                .findFirst()
                .orElseThrow();
        TaskSummaryVO duplicateItemSummary = summaries.stream()
                .filter(summary -> "TASK_INDEX_1".equals(summary.getTaskCode()))
                .findFirst()
                .orElseThrow();
        TaskSummaryVO unavailableItemSummary = summaries.stream()
                .filter(summary -> "TASK_PARSE_2".equals(summary.getTaskCode()))
                .findFirst()
                .orElseThrow();
        assertEquals("积分规则", firstItemSummary.getItemTitle());
        assertEquals("积分规则", duplicateItemSummary.getItemTitle());
        assertEquals("parse", firstItemSummary.getTaskType());
        assertEquals("success", firstItemSummary.getTaskStatus());
        assertEquals(100, firstItemSummary.getProgress());
        assertEquals(50, duplicateItemSummary.getProgress());
        assertEquals(0, unavailableItemSummary.getProgress());
        assertEquals(null, unavailableItemSummary.getItemTitle());
        verify(knowledgeItemRepository).findById(101L);
        verify(knowledgeItemRepository).findById(202L);
    }

    @Test
    void shouldProjectSyncRunWhenSyncTaskIsCancelled() {
        TaskEntity task = task(1L, "TASK_SYNC_1", 101L, TaskType.SYNC, TaskStatus.PENDING);
        when(taskRepository.findByCode("TASK_SYNC_1")).thenReturn(task);
        when(taskRepository.cancelTask("TASK_SYNC_1")).thenReturn(1);

        service().cancel("TASK_SYNC_1");

        verify(sourceSyncRunRepository).fail(org.mockito.ArgumentMatchers.eq("TASK_SYNC_1"),
                org.mockito.ArgumentMatchers.eq("sync_cancelled"),
                org.mockito.ArgumentMatchers.eq("同步任务已取消"),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldIgnoreFailedTask() {
        when(taskRepository.markIgnored("TASK_FAIL_1")).thenReturn(1);

        service().ignore("TASK_FAIL_1");

        verify(taskRepository).markIgnored("TASK_FAIL_1");
    }

    @Test
    void shouldRejectIgnoreWhenTaskIsNotFailed() {
        when(taskRepository.markIgnored("TASK_OK_1")).thenReturn(0);

        assertThrows(BizException.class, () -> service().ignore("TASK_OK_1"));
    }

    @Test
    void shouldNotProjectSyncRunWhenCancellationDoesNotChangeTask() {
        TaskEntity task = task(1L, "TASK_SYNC_1", 101L, TaskType.SYNC, TaskStatus.SUCCESS);
        when(taskRepository.findByCode("TASK_SYNC_1")).thenReturn(task);
        when(taskRepository.cancelTask("TASK_SYNC_1")).thenReturn(0);

        service().cancel("TASK_SYNC_1");

        verify(sourceSyncRunRepository, never()).fail(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldDelegateCancellationUsingTheOriginalTaskCode() {
        when(taskRepository.findByCode("TASK_REINDEX_101")).thenReturn(
                task(1L, "TASK_REINDEX_101", 101L, TaskType.REINDEX, TaskStatus.PENDING));
        when(taskRepository.cancelTask("TASK_REINDEX_101")).thenReturn(1);

        service().cancel("TASK_REINDEX_101");

        verify(taskRepository).cancelTask("TASK_REINDEX_101");
        verify(sourceSyncRunRepository, never()).fail(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private TaskDomainService service() {
        return new TaskDomainService(taskRepository, knowledgeItemRepository, sourceSyncRunRepository, taskStageRepository);
    }

    private TaskEntity task(Long id, String taskCode, Long itemId, TaskType taskType, TaskStatus taskStatus) {
        TaskEntity entity = new TaskEntity();
        entity.setId(id);
        entity.setTaskCode(taskCode);
        entity.setItemId(itemId);
        entity.setTaskType(taskType);
        entity.setTaskStatus(taskStatus);
        entity.setSourceType(SourceType.API_PUSH);
        return entity;
    }
}
