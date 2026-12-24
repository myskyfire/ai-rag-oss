package com.airag.controller;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.KnowledgeMaintenanceTicketEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.KnowledgeMaintenanceTicketRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 知识维护工单入口单测：可见范围、关闭权限与转入审批桥接。 */
class KnowledgeMaintenanceTicketControllerTest {

    private KnowledgeMaintenanceTicketRepository ticketRepository;
    private KnowledgeItemRepository knowledgeItemRepository;
    private LifecycleReviewUseCase lifecycleReviewUseCase;
    private KnowledgeMaintenanceTicketController controller;
    private MockedStatic<PermissionHelper> permission;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(KnowledgeMaintenanceTicketRepository.class);
        knowledgeItemRepository = mock(KnowledgeItemRepository.class);
        lifecycleReviewUseCase = mock(LifecycleReviewUseCase.class);
        controller = new KnowledgeMaintenanceTicketController(
                ticketRepository, knowledgeItemRepository, lifecycleReviewUseCase);
        permission = mockStatic(PermissionHelper.class);
    }

    @AfterEach
    void tearDown() {
        permission.close();
    }

    private KnowledgeMaintenanceTicketEntity ticket() {
        KnowledgeMaintenanceTicketEntity t = new KnowledgeMaintenanceTicketEntity();
        t.setId(55L);
        t.setItemId(100L);
        t.setKbId(10L);
        t.setStatus(KnowledgeMaintenanceTicketEntity.STATUS_OPEN);
        t.setIssueType("knowledge_stale");
        t.setSource("user_feedback");
        t.setReportedBy(7001L);
        return t;
    }

    private KnowledgeItemEntity item() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(100L);
        item.setOwnerId(201L);
        when(knowledgeItemRepository.findById(100L)).thenReturn(item);
        return item;
    }

    @Test
    @DisplayName("管理员查询全量，普通用户按自己的可见范围查询")
    void listRespectsVisibility() {
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(true);
        permission.when(PermissionHelper::getCurrentUserId).thenReturn(900L);
        when(ticketRepository.findPage(1, 20, null, null, null, null, 900L, true))
                .thenReturn(List.of(ticket()));
        when(ticketRepository.countPage(null, null, null, null, 900L, true)).thenReturn(1L);

        PageVO<KnowledgeMaintenanceTicketEntity> adminPage =
                controller.list(1, 20, null, null, null, null).getData();
        assertEquals(1, adminPage.getList().size());
        assertEquals(1L, adminPage.getTotal());

        permission.when(PermissionHelper::isTeamAdmin).thenReturn(false);
        when(ticketRepository.findPage(1, 20, "open", null, "user_feedback", 10L, 900L, false))
                .thenReturn(List.of());
        when(ticketRepository.countPage("open", null, "user_feedback", 10L, 900L, false))
                .thenReturn(0L);

        PageVO<KnowledgeMaintenanceTicketEntity> userPage =
                controller.list(1, 20, "open", null, "user_feedback", 10L).getData();
        assertTrue(userPage.getList().isEmpty());
        assertEquals(0L, userPage.getTotal());
    }

    @Test
    @DisplayName("文档负责人可关闭工单，无关用户被拒绝")
    void closeRequiresOwnerOrAdmin() {
        item();
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(false);
        permission.when(PermissionHelper::getCurrentUserId).thenReturn(999L);
        when(ticketRepository.findById(55L)).thenReturn(ticket());

        assertThrows(BizException.class, () -> controller.close(55L));
        verify(ticketRepository, never()).close(anyLong());

        permission.when(PermissionHelper::getCurrentUserId).thenReturn(201L);
        controller.close(55L);
        verify(ticketRepository).close(55L);
    }

    @Test
    @DisplayName("转入审批调用生命周期弃用并关闭工单")
    void deprecateBridgesToLifecycleApproval() {
        item();
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(false);
        permission.when(PermissionHelper::getCurrentUserId).thenReturn(201L);
        when(ticketRepository.findById(55L)).thenReturn(ticket());
        when(lifecycleReviewUseCase.deprecate(100L))
                .thenReturn(new TransitionResult(true, "published", "deprecated", "已弃用"));

        controller.deprecate(55L);

        verify(lifecycleReviewUseCase).deprecate(100L);
        verify(ticketRepository).close(55L);
    }

    @Test
    @DisplayName("转入审批失败时不关闭工单")
    void deprecateFailureKeepsTicketOpen() {
        item();
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(true);
        when(ticketRepository.findById(55L)).thenReturn(ticket());
        when(lifecycleReviewUseCase.deprecate(100L))
                .thenReturn(new TransitionResult(false, "deprecated", "deprecated", "当前状态不允许弃用"));

        assertThrows(BizException.class, () -> controller.deprecate(55L));
        verify(ticketRepository, never()).close(anyLong());
    }
}
