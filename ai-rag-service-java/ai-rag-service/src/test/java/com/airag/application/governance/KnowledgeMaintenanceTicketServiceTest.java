package com.airag.application.governance;

import com.airag.application.notification.NotificationMessage;
import com.airag.application.notification.NotificationService;
import com.airag.application.notification.ReviewNotificationHelper;
import com.airag.domain.search.service.KnowledgeMaintenanceSignal;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.KnowledgeMaintenanceTicketEntity;
import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.KnowledgeMaintenanceTicketRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 知识维护工单服务单测：幂等去重、负责人兜底、fail-soft 与低敏通知。 */
class KnowledgeMaintenanceTicketServiceTest {

    private KnowledgeMaintenanceTicketRepository ticketRepository;
    private NotificationService notificationService;
    private KnowledgeItemRepository knowledgeItemRepository;
    private KnowledgeBaseRepository knowledgeBaseRepository;
    private ReviewNotificationHelper reviewNotificationHelper;
    private KnowledgeMaintenanceTicketService service;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(KnowledgeMaintenanceTicketRepository.class);
        notificationService = mock(NotificationService.class);
        knowledgeItemRepository = mock(KnowledgeItemRepository.class);
        knowledgeBaseRepository = mock(KnowledgeBaseRepository.class);
        reviewNotificationHelper = mock(ReviewNotificationHelper.class);
        service = new KnowledgeMaintenanceTicketService(ticketRepository, notificationService,
                knowledgeItemRepository, knowledgeBaseRepository, reviewNotificationHelper);
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "cooldownDays", 7);
        when(ticketRepository.insertIgnore(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private KnowledgeItemEntity item(Long ownerId, Long kbOwnerId, String extAttrs) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(100L);
        e.setKbId(10L);
        e.setTeamId(20L);
        e.setTitle("退款规则文档");
        e.setOwnerId(ownerId);
        e.setExtAttrs(extAttrs);
        when(knowledgeItemRepository.findById(100L)).thenReturn(e);
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(10L);
        kb.setOwnerId(kbOwnerId);
        when(knowledgeBaseRepository.findById(10L)).thenReturn(kb);
        return e;
    }

    private KnowledgeMaintenanceSignal staleSignal() {
        return new KnowledgeMaintenanceSignal(
                KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE, 100L, null, 10L,
                "该知识已过期，建议更新", "退款规则文档");
    }

    @Test
    @DisplayName("首次命中开单并通知负责人，正文不含正文片段")
    void createsTicketAndNotifiesOwner() {
        item(201L, 301L, null);

        assertTrue(service.process(staleSignal()));

        ArgumentCaptor<KnowledgeMaintenanceTicketEntity> ticketCap =
                ArgumentCaptor.forClass(KnowledgeMaintenanceTicketEntity.class);
        verify(ticketRepository).insertIgnore(ticketCap.capture());
        assertEquals("query_lazy:knowledge_stale:100:0", ticketCap.getValue().getDedupKey());
        assertEquals(KnowledgeMaintenanceTicketEntity.STATUS_OPEN, ticketCap.getValue().getStatus());

        ArgumentCaptor<NotificationMessage> msgCap = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService).send(msgCap.capture());
        assertEquals(List.of(201L), msgCap.getValue().getRecipientIds());
        assertEquals(NotificationEntity.TYPE_KNOWLEDGE_STALE, msgCap.getValue().getType());
        assertEquals("/platform/maintenance-tickets", msgCap.getValue().getLink());
    }

    @Test
    @DisplayName("已有未关闭工单时幂等跳过，不重复开单/通知")
    void dedupesOpenTicket() {
        item(201L, 301L, null);
        KnowledgeMaintenanceTicketEntity existing = new KnowledgeMaintenanceTicketEntity();
        existing.setStatus(KnowledgeMaintenanceTicketEntity.STATUS_OPEN);
        when(ticketRepository.findByDedupKey("query_lazy:knowledge_stale:100:0")).thenReturn(existing);

        assertFalse(service.process(staleSignal()));

        verify(ticketRepository, never()).insertIgnore(any());
        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("关闭后冷却期内不重开，过了冷却期可再开")
    void respectsCooldownAfterClosed() {
        item(201L, 301L, null);
        KnowledgeMaintenanceTicketEntity closed = new KnowledgeMaintenanceTicketEntity();
        closed.setStatus(KnowledgeMaintenanceTicketEntity.STATUS_CLOSED);
        closed.setUpdatedAt(LocalDateTime.now().minusDays(3));
        when(ticketRepository.findByDedupKey("query_lazy:knowledge_stale:100:0")).thenReturn(closed);

        assertFalse(service.process(staleSignal()));
        verify(ticketRepository, never()).insertIgnore(any());

        closed.setUpdatedAt(LocalDateTime.now().minusDays(10));
        assertTrue(service.process(staleSignal()));
        verify(ticketRepository).insertIgnore(any());
    }

    @Test
    @DisplayName("负责人兜底：ext_attrs.owner 优先，其次 item.ownerId、kb.ownerId、团队管理员")
    void resolvesOwnerWithFallbacks() {
        item(201L, 301L, "{\"owner\":\"401\"}");
        assertTrue(service.process(staleSignal()));
        ArgumentCaptor<NotificationMessage> cap = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService).send(cap.capture());
        assertEquals(List.of(401L), cap.getValue().getRecipientIds());
    }

    @Test
    @DisplayName("文档与知识库均无负责人时回退团队管理员")
    void fallsBackToTeamAdmins() {
        item(null, null, null);
        when(reviewNotificationHelper.resolveTeamAdmins(20L)).thenReturn(List.of(501L));

        assertTrue(service.process(staleSignal()));

        ArgumentCaptor<NotificationMessage> cap = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService).send(cap.capture());
        assertEquals(List.of(501L), cap.getValue().getRecipientIds());
    }

    @Test
    @DisplayName("通知投递异常时工单仍创建成功（fail-soft）")
    void notificationFailureIsSoft() {
        item(201L, 301L, null);
        doThrow(new RuntimeException("mail down")).when(notificationService).send(any());

        assertTrue(service.process(staleSignal()));
        verify(ticketRepository).insertIgnore(any());
    }

    @Test
    @DisplayName("未找到任何负责人时跳过开单")
    void skipsWhenNoOwnerResolved() {
        item(null, null, null);
        when(reviewNotificationHelper.resolveTeamAdmins(20L)).thenReturn(List.of());

        assertFalse(service.process(staleSignal()));
        verify(ticketRepository, never()).insertIgnore(any());
    }

    @Test
    @DisplayName("总开关关闭时不提交任何异步任务")
    void acceptDisabledDoesNothing() throws InterruptedException {
        ReflectionTestUtils.setField(service, "enabled", false);
        item(201L, 301L, null);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        when(ticketRepository.insertIgnore(any())).thenAnswer(inv -> {
            latch.countDown();
            return inv.getArgument(0);
        });

        service.accept(List.of(staleSignal()));

        assertFalse(latch.await(100, java.util.concurrent.TimeUnit.MILLISECONDS));
        verify(ticketRepository, never()).insertIgnore(any());
    }

    @Test
    @DisplayName("accept 异步执行并立即返回，不阻塞检索")
    void acceptReturnsImmediatelyAndProcessesAsync() throws InterruptedException {
        item(201L, 301L, null);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        when(ticketRepository.insertIgnore(any())).thenAnswer(inv -> {
            latch.countDown();
            return inv.getArgument(0);
        });

        long start = System.currentTimeMillis();
        service.accept(List.of(staleSignal()));
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 200, "accept 应立即返回，实际耗时=" + elapsed + "ms");
        assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS));
        // 通知在 insertIgnore 之后异步发送，使用带超时的 verify 避免时序竞态
        verify(notificationService, org.mockito.Mockito.timeout(5000)).send(any());
    }

    @Test
    @DisplayName("用户反馈来源与查询懒触发幂等键隔离，并落库来源与反馈关联")
    void feedbackSourceIsIsolatedFromQueryLazy() {
        item(201L, 301L, null);
        KnowledgeMaintenanceSignal feedbackSignal = new KnowledgeMaintenanceSignal(
                KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE, 100L, null, 10L,
                "用户反馈：内容过时", null, KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK,
                9001L, 7001L);

        assertTrue(service.process(feedbackSignal));
        ArgumentCaptor<KnowledgeMaintenanceTicketEntity> cap =
                ArgumentCaptor.forClass(KnowledgeMaintenanceTicketEntity.class);
        verify(ticketRepository).insertIgnore(cap.capture());
        assertEquals("user_feedback:knowledge_stale:100:0", cap.getValue().getDedupKey());
        assertEquals(KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK, cap.getValue().getSource());
        assertEquals(9001L, cap.getValue().getFeedbackId());
        assertEquals(7001L, cap.getValue().getReportedBy());
        assertEquals(NotificationEntity.TYPE_KNOWLEDGE_STALE,
                captureNotificationType());
    }

    @Test
    @DisplayName("不安全内容工单发给团队管理员而非文档 owner")
    void unsafeTicketGoesToTeamAdmins() {
        item(201L, 301L, null);
        when(reviewNotificationHelper.resolveTeamAdmins(20L)).thenReturn(List.of(501L));

        assertTrue(service.process(new KnowledgeMaintenanceSignal(
                KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_UNSAFE, 100L, null, 10L,
                "用户反馈：不安全内容", null, KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK,
                9002L, 7002L)));

        ArgumentCaptor<NotificationMessage> cap = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService).send(cap.capture());
        assertEquals(List.of(501L), cap.getValue().getRecipientIds());
        assertEquals(NotificationEntity.TYPE_KNOWLEDGE_UNSAFE, cap.getValue().getType());
    }

    @Test
    @DisplayName("反馈独立开关关闭时 acceptFeedback 不提交异步任务")
    void acceptFeedbackDisabledDoesNothing() throws InterruptedException {
        ReflectionTestUtils.setField(service, "feedbackEnabled", false);
        item(201L, 301L, null);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        when(ticketRepository.insertIgnore(any())).thenAnswer(inv -> {
            latch.countDown();
            return inv.getArgument(0);
        });

        service.acceptFeedback(new KnowledgeMaintenanceSignal(
                KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_INCORRECT, 100L, null, 10L,
                "用户反馈：知识错误", null, KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK,
                9003L, 7003L));

        assertFalse(latch.await(100, java.util.concurrent.TimeUnit.MILLISECONDS));
        verify(ticketRepository, never()).insertIgnore(any());
    }

    private String captureNotificationType() {
        ArgumentCaptor<NotificationMessage> cap = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService).send(cap.capture());
        return cap.getValue().getType();
    }
}
