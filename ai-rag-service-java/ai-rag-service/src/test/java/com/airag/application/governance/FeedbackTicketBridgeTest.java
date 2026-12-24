package com.airag.application.governance;

import com.airag.domain.enums.FeedbackCategory;
import com.airag.domain.search.service.KnowledgeMaintenanceSignal;
import com.airag.infrastructure.entity.FeedbackLogEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 用户反馈 → 知识维护工单桥接单测。 */
class FeedbackTicketBridgeTest {

    private KnowledgeItemRepository knowledgeItemRepository;
    private KnowledgeMaintenanceTicketService ticketService;
    private FeedbackTicketBridge bridge;

    @BeforeEach
    void setUp() {
        knowledgeItemRepository = mock(KnowledgeItemRepository.class);
        ticketService = mock(KnowledgeMaintenanceTicketService.class);
        bridge = new FeedbackTicketBridge(knowledgeItemRepository, ticketService);

        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(100L);
        item.setKbId(10L);
        item.setTitle("退款规则文档");
        when(knowledgeItemRepository.findById(100L)).thenReturn(item);
    }

    private FeedbackLogEntity feedback(String category, Long itemId, String text) {
        FeedbackLogEntity f = new FeedbackLogEntity();
        f.setId(9001L);
        f.setUserId(7001L);
        f.setCategory(category);
        f.setRelatedItemId(itemId);
        f.setFeedbackText(text);
        return f;
    }

    @Test
    @DisplayName("过时/错误/不安全三类严重反馈转为工单信号，正文低敏且截断")
    void mapsSevereCategories() {
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.STALE.getCode(), 100L, "政策  已改\n见新版"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.INCORRECT.getCode(), 100L, "这条不对"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.UNSAFE.getCode(), 100L, null));

        ArgumentCaptor<KnowledgeMaintenanceSignal> cap =
                ArgumentCaptor.forClass(KnowledgeMaintenanceSignal.class);
        verify(ticketService, times(3)).acceptFeedback(cap.capture());
        var signals = cap.getAllValues();
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE, signals.get(0).issueType());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_INCORRECT, signals.get(1).issueType());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_UNSAFE, signals.get(2).issueType());
        assertEquals(KnowledgeMaintenanceSignal.SOURCE_USER_FEEDBACK, signals.get(0).source());
        assertEquals(9001L, signals.get(0).feedbackId());
        assertEquals(7001L, signals.get(0).reportedBy());
        assertEquals(10L, signals.get(0).kbId());
        assertEquals("用户反馈：内容过时（政策 已改 见新版）", signals.get(0).reason());
        assertEquals("用户反馈：不安全内容", signals.get(2).reason());
        assertNull(signals.get(0).evidence());
    }

    @Test
    @DisplayName("非严重分类与无关联文档的反馈不开单")
    void skipsNonSevereOrUnboundFeedback() {
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.HELPFUL.getCode(), 100L, "有用"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.IRRELEVANT.getCode(), 100L, "不相关"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.MISSING.getCode(), 100L, "缺内容"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.STALE.getCode(), null, "过时"));
        bridge.onFeedbackSubmitted(feedback(FeedbackCategory.INCORRECT.getCode(), 999L, "错误"));

        verifyNoInteractions(ticketService);
    }

    @Test
    @DisplayName("桥接异常被吞掉，不影响反馈提交")
    void bridgeFailureIsSoft() {
        when(knowledgeItemRepository.findById(100L)).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() ->
                bridge.onFeedbackSubmitted(feedback(FeedbackCategory.STALE.getCode(), 100L, "过时")));
        verifyNoInteractions(ticketService);
    }
}
