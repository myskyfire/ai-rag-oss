package com.airag.domain.review;

import com.airag.application.webhook.WebhookEventPublisher;
import com.airag.domain.review.LifecycleReviewService.Action;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LifecycleReviewServiceTest {

    private KnowledgeItemRepository itemRepository;
    private ReviewAuditRepository auditRepository;
    private LifecycleReviewService service;

    private KnowledgeItemEntity item(long id, String reviewStatus) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setReviewStatus(reviewStatus);
        return e;
    }

    @BeforeEach
    void setUp() {
        itemRepository = mock(KnowledgeItemRepository.class);
        auditRepository = mock(ReviewAuditRepository.class);
        service = new LifecycleReviewService(itemRepository, auditRepository, mock(WebhookEventPublisher.class));
        ReflectionTestUtils.setField(service, "enabled", true);
        when(itemRepository.updateReviewStatus(anyLong(), any(), any(), any(), any(), any())).thenReturn(1);
    }

    @Test
    @DisplayName("默认关闭时所有操作拒绝")
    void disabledRejects() {
        ReflectionTestUtils.setField(service, "enabled", false);
        TransitionResult r = service.transition(item(1L, "draft"), Action.SUBMIT, "1", null);
        assertFalse(r.ok());
        assertTrue(r.message().contains("未启用"));
    }

    @Test
    @DisplayName("合法主流程：draft→in_review→published→deprecated→archived→restore")
    void happyPath() {
        assertTrue(service.transition(item(1L, "draft"), Action.SUBMIT, "1", null).ok());
        assertTrue(service.transition(item(1L, "in_review"), Action.APPROVE, "2", "ok").ok());
        assertTrue(service.transition(item(1L, "published"), Action.DEPRECATE, "1", null).ok());
        assertTrue(service.transition(item(1L, "deprecated"), Action.ARCHIVE, "1", null).ok());
        TransitionResult restored = service.transition(item(1L, "archived"), Action.RESTORE, "1", null);
        assertTrue(restored.ok());
        assertEquals("published", restored.to());
        verify(auditRepository, times(5)).save(any());
    }

    @Test
    @DisplayName("非法跃迁被拒绝：published 不能 submit")
    void illegalTransitionRejected() {
        TransitionResult r = service.transition(item(1L, "published"), Action.SUBMIT, "1", null);
        assertFalse(r.ok());
        verify(itemRepository, never()).updateReviewStatus(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("驳回必须带意见")
    void rejectRequiresComment() {
        TransitionResult r = service.transition(item(1L, "in_review"), Action.REJECT, "2", "  ");
        assertFalse(r.ok());
        assertTrue(r.message().contains("意见"));
    }

    @Test
    @DisplayName("CAS 冲突：状态已变时返回失败，不写留痕")
    void casConflict() {
        when(itemRepository.updateReviewStatus(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);
        TransitionResult r = service.transition(item(1L, "draft"), Action.SUBMIT, "1", null);
        assertFalse(r.ok());
        verify(auditRepository, never()).save(any());
    }

    @Test
    @DisplayName("未知状态回退 published，行为向前兼容")
    void unknownStatusFallsBackPublished() {
        assertEquals(ReviewStatus.PUBLISHED, ReviewStatus.fromCode("garbage"));
        TransitionResult r = service.transition(item(1L, "garbage"), Action.DEPRECATE, "1", null);
        assertTrue(r.ok());
        assertEquals("published", r.from());
    }
}
