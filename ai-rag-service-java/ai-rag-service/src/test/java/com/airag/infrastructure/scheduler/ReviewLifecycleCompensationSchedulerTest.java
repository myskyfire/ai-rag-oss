package com.airag.infrastructure.scheduler;

import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.mapper.KnowledgeItemMapper;
import com.airag.infrastructure.repository.TaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 阶段五悬挂态补偿单测。 */
class ReviewLifecycleCompensationSchedulerTest {

    private KnowledgeItemMapper itemMapper;
    private TaskRepository taskRepository;
    private KnowledgeItemDomainService domainService;
    private ReviewLifecycleCompensationScheduler scheduler;

    @BeforeEach
    void setUp() {
        itemMapper = mock(KnowledgeItemMapper.class);
        taskRepository = mock(TaskRepository.class);
        domainService = mock(KnowledgeItemDomainService.class);
        scheduler = new ReviewLifecycleCompensationScheduler(itemMapper, taskRepository, domainService);
        ReflectionTestUtils.setField(scheduler, "enabled", true);
        ReflectionTestUtils.setField(scheduler, "pendingIndexStaleMinutes", 10L);
        ReflectionTestUtils.setField(scheduler, "inReviewStaleHours", 24L);
    }

    private KnowledgeItemEntity item(Long id, String status) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setKbId(1L);
        e.setTitle("悬挂文档");
        e.setReviewStatus(status);
        e.setIsDeleted(0);
        e.setUpdateTime(LocalDateTime.now().minusHours(48));
        return e;
    }

    @Test
    @DisplayName("approved_pending_index 超时且无活跃任务：补下发入库")
    void compensatesStuckPendingIndex() {
        when(itemMapper.selectList(any())).thenReturn(List.of(item(5L, "approved_pending_index")));
        when(taskRepository.hasActiveTaskForItem(5L)).thenReturn(false);
        when(domainService.enqueueIngestForItem(5L)).thenReturn("TASK_5");
        scheduler.compensateStuckPendingIndex();
        verify(domainService).enqueueIngestForItem(5L);
    }

    @Test
    @DisplayName("approved_pending_index 超时但已有活跃任务：跳过，不重复下发")
    void skipsWhenActiveTaskExists() {
        when(itemMapper.selectList(any())).thenReturn(List.of(item(5L, "approved_pending_index")));
        when(taskRepository.hasActiveTaskForItem(5L)).thenReturn(true);
        scheduler.compensateStuckPendingIndex();
        verify(domainService, never()).enqueueIngestForItem(any());
    }

    @Test
    @DisplayName("关闭开关时不查库")
    void disabledSkipsEverything() {
        ReflectionTestUtils.setField(scheduler, "enabled", false);
        scheduler.compensateStuckPendingIndex();
        scheduler.warnStuckInReview();
        verifyNoInteractions(itemMapper, domainService);
    }

    @Test
    @DisplayName("待审超时：只告警，绝不自动跃迁状态")
    void inReviewOnlyWarns() {
        when(itemMapper.selectList(any())).thenReturn(List.of(item(6L, "in_review")));
        assertDoesNotThrow(() -> scheduler.warnStuckInReview());
        // 不自动入库、不自动改状态：只查了一次列表，无写入
        verify(domainService, never()).enqueueIngestForItem(any());
        verify(itemMapper, never()).update(any(), any());
    }
}
