package com.airag.application.review;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.review.LifecycleReviewService;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.mockito.MockedStatic;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 审批用例单测：团队 ADMIN+ 审批权限、待审列表越权防护。
 */
@Tag("security-regression")
class LifecycleReviewUseCaseTest {

    private LifecycleReviewService reviewService;
    private KnowledgeItemRepository itemRepository;
    private ReviewAuditRepository auditRepository;
    private KnowledgeBaseRepository kbRepository;
    private TeamAuthorizationService authorizationService;
    private CurrentIdentityProvider identityProvider;
    private KnowledgeItemDomainService domainService;
    private LifecycleReviewUseCase useCase;

    @BeforeEach
    void setUp() {
        reviewService = mock(LifecycleReviewService.class);
        itemRepository = mock(KnowledgeItemRepository.class);
        auditRepository = mock(ReviewAuditRepository.class);
        kbRepository = mock(KnowledgeBaseRepository.class);
        authorizationService = mock(TeamAuthorizationService.class);
        identityProvider = mock(CurrentIdentityProvider.class);
        domainService = mock(KnowledgeItemDomainService.class);
        useCase = new LifecycleReviewUseCase(reviewService, itemRepository, auditRepository,
                kbRepository, authorizationService, identityProvider, domainService);
        when(reviewService.transition(any(), any(), any(), nullable(String.class)))
                .thenReturn(new TransitionResult(true, "in_review", "approved_pending_index", "ok"));
    }

    private KnowledgeItemEntity item() {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(100L);
        e.setKbId(9L);
        e.setTeamId(7L);
        e.setReviewStatus("in_review");
        return e;
    }

    @Test
    @DisplayName("团队 ADMIN+ 可审批本团队条目")
    void teamAdminCanApprove() {
        KnowledgeItemEntity item = item();
        when(itemRepository.findById(100L)).thenReturn(item);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);
        when(authorizationService.isAdminPlus(7L, 5L)).thenReturn(true);

        assertDoesNotThrow(() -> useCase.approve(100L, "ok"));
        verify(reviewService).transition(eq(item), eq(LifecycleReviewService.Action.APPROVE), any(), eq("ok"));
    }

    @Test
    @DisplayName("普通成员不可审批")
    void memberCannotApprove() {
        when(itemRepository.findById(100L)).thenReturn(item());
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(6L);
        when(authorizationService.isAdminPlus(any(), anyLong())).thenReturn(false);

        assertThrows(BizException.class, () -> useCase.approve(100L, "no"));
        verify(reviewService, never()).transition(any(), any(), any(), any());
    }

    @Test
    @DisplayName("平台超管可跨团队审批")
    void platformAdminCanApprove() {
        when(itemRepository.findById(100L)).thenReturn(item());
        when(authorizationService.isPlatformAdmin()).thenReturn(true);

        assertDoesNotThrow(() -> useCase.reject(100L, "bad"));
        verify(reviewService).transition(any(), eq(LifecycleReviewService.Action.REJECT), any(), eq("bad"));
    }

    @Test
    @DisplayName("无 team_id 时按 KB 归属回查团队")
    void teamIdFallsBackToKb() {
        KnowledgeItemEntity item = item();
        item.setTeamId(null);
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setTeamId(7L);
        when(itemRepository.findById(100L)).thenReturn(item);
        when(kbRepository.findById(9L)).thenReturn(kb);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);
        when(authorizationService.isAdminPlus(7L, 5L)).thenReturn(true);

        assertDoesNotThrow(() -> useCase.approve(100L, null));
        verify(authorizationService).isAdminPlus(7L, 5L);
    }

    @Test
    @DisplayName("待审列表：平台超管不传团队可查全部")
    void platformAdminListsAll() {
        Page<KnowledgeItemEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(item()));
        page.setTotal(1);
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        when(itemRepository.selectPendingReviewPage(isNull(), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(page);

        PageVO<KnowledgeItemDetailVO> result = useCase.listPending(null, null, null, 1, 20);
        assertEquals(1, result.getTotal());
        assertEquals(1, result.getList().size());
        assertEquals("in_review", result.getList().get(0).getReviewStatus());
    }

    @Test
    @DisplayName("待审列表：非超管未指定团队/kb 报 400")
    void memberMustSpecifyScope() {
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(6L);

        assertThrows(BizException.class, () -> useCase.listPending(null, null, null, 1, 20));
    }

    @Test
    @DisplayName("V2：上传者确认 continue 记录审计（责任可溯源）")
    void confirmScanContinueWritesAudit() {
        KnowledgeItemEntity item = item();
        item.setCreatedBy(42L); // 当前用户即上传者
        when(itemRepository.findById(100L)).thenReturn(item);
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        useCase.confirmScan(100L, "continue");
        verify(auditRepository, atLeastOnce()).save(argThat(a ->
                "scan_confirm_continue".equals(a.getAction())
                        && "42".equals(a.getActor())));
    }

    @Test
    @DisplayName("V2：非上传者、非管理员不能确认扫描结果")
    void confirmScanRejectsNonUploader() {
        KnowledgeItemEntity item = item();
        item.setCreatedBy(99L);
        when(itemRepository.findById(100L)).thenReturn(item);
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(authorizationService.isAdminPlus(7L, 42L)).thenReturn(false);
        assertThrows(BizException.class, () -> useCase.confirmScan(100L, "continue"));
    }

    @Test
    @DisplayName("方案乙 cancel：条目退回 draft 且回收对象，审计留痕")
    void confirmScanCancelFallsBackToDraft() {
        KnowledgeItemEntity item = item();
        item.setCreatedBy(42L);
        when(itemRepository.findById(100L)).thenReturn(item);
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(itemRepository.updateReviewStatus(100L, "in_review", "draft", null, null, null)).thenReturn(1);
        useCase.confirmScan(100L, "cancel");
        verify(itemRepository).updateReviewStatus(100L, "in_review", "draft", null, null, null);
        verify(auditRepository, atLeastOnce()).save(argThat(a ->
                "scan_confirm_cancel".equals(a.getAction())));
    }

    @Test
    @DisplayName("方案乙 continue + 管理员：责任自负直接入库并留痕")
    void confirmScanAdminContinueEnqueuesIngest() {
        KnowledgeItemEntity item = item();
        item.setCreatedBy(42L);
        when(itemRepository.findById(100L)).thenReturn(item);
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        when(itemRepository.updateReviewStatus(100L, "in_review", "approved_pending_index", null, null, null)).thenReturn(1);
        useCase.confirmScan(100L, "continue");
        verify(domainService).enqueueIngestForItem(100L);
        verify(auditRepository, atLeastOnce()).save(argThat(a ->
                "admin_bypass_after_confirm".equals(a.getAction())));
    }

    @Test
    @DisplayName("V2：非法确认动作被拒绝")
    void confirmScanRejectsInvalidAction() {
        when(itemRepository.findById(100L)).thenReturn(item());
        assertThrows(BizException.class, () -> useCase.confirmScan(100L, "maybe"));
    }

    @Test
    @DisplayName("待审列表：非超管指定 kb 时校验该团队 ADMIN+")
    void nonAdminCannotListKbPending() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(9L);
        kb.setTeamId(7L);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(kbRepository.findById(9L)).thenReturn(kb);
        when(identityProvider.getCurrentUserId()).thenReturn(6L);
        doThrow(new BizException(com.airag.common.constant.ErrorCodes.FORBIDDEN, "无权限"))
                .when(authorizationService).requireAdminPlus(7L, 6L);

        assertThrows(BizException.class, () -> useCase.listPending(null, 9L, null, 1, 20));
    }

    @Test
    @DisplayName("待审列表：团队管理员按团队查到本团队待审条目（归属字段已落库）")
    void teamAdminListsPendingByTeamId() {
        Page<KnowledgeItemEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(item()));
        page.setTotal(1);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);
        when(itemRepository.selectPendingReviewPage(eq(7L), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(page);

        PageVO<KnowledgeItemDetailVO> result = useCase.listPending(7L, null, null, 1, 20);

        assertEquals(1, result.getTotal());
        assertEquals(1, result.getList().size());
        verify(authorizationService).requireAdminPlus(7L, 5L);
        verify(itemRepository).selectPendingReviewPage(eq(7L), isNull(), isNull(), eq(1), eq(20));
    }

    @Test
    @DisplayName("待审列表：团队管理员按 kb 归属团队查到待审条目")
    void teamAdminListsPendingByKbId() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(9L);
        kb.setTeamId(7L);
        Page<KnowledgeItemEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(item()));
        page.setTotal(1);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(kbRepository.findById(9L)).thenReturn(kb);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);
        when(itemRepository.selectPendingReviewPage(eq(7L), eq(9L), isNull(), eq(1), eq(20)))
                .thenReturn(page);

        PageVO<KnowledgeItemDetailVO> result = useCase.listPending(null, 9L, null, 1, 20);

        assertEquals(1, result.getList().size());
        assertEquals("in_review", result.getList().get(0).getReviewStatus());
        verify(authorizationService).requireAdminPlus(7L, 5L);
    }

    // ===== 删除审批分流：仅已发布进审批，未发布态直接删除 =====

    @Test
    @DisplayName("删除审批开启：published 走 pending_delete 审批，不直接物理删除")
    void requestDeletePublishedEntersApproval() {
        KnowledgeItemEntity item = item();
        item.setReviewStatus("published");
        when(itemRepository.findById(100L)).thenReturn(item);
        when(reviewService.isEnabled()).thenReturn(true);
        when(reviewService.transition(eq(item), eq(LifecycleReviewService.Action.REQUEST_DELETE), any(), isNull()))
                .thenReturn(new TransitionResult(true, "published", "pending_delete", null));
        try (MockedStatic<PermissionHelper> permission = mockStatic(PermissionHelper.class)) {
            permission.when(PermissionHelper::isAdmin).thenReturn(true);
            permission.when(PermissionHelper::getCurrentUserId).thenReturn(5L);

            TransitionResult res = useCase.requestDelete(100L);

            assertTrue(res.ok());
            assertEquals("pending_delete", res.to());
            verify(reviewService).transition(eq(item), eq(LifecycleReviewService.Action.REQUEST_DELETE), any(), isNull());
            verify(domainService, never()).deleteItem(anyLong());
        }
    }

    @Test
    @DisplayName("删除审批开启：未发布态直接删除并留痕，不走 REQUEST_DELETE 状态机")
    void requestDeleteUnpublishedDirectlyDeletes() {
        for (String status : List.of("draft", "in_review", "approved_pending_index", "deprecated", "archived")) {
            reset(reviewService, domainService, auditRepository);
            when(reviewService.isEnabled()).thenReturn(true);
            KnowledgeItemEntity item = item();
            item.setReviewStatus(status);
            when(itemRepository.findById(100L)).thenReturn(item);
            try (MockedStatic<PermissionHelper> permission = mockStatic(PermissionHelper.class)) {
                permission.when(PermissionHelper::isAdmin).thenReturn(true);
                permission.when(PermissionHelper::getCurrentUserId).thenReturn(5L);

                TransitionResult res = useCase.requestDelete(100L);

                assertTrue(res.ok(), status);
                assertEquals("deleted", res.to(), status);
                verify(domainService).deleteItem(100L);
                verify(reviewService, never()).transition(any(), any(), any(), any());
                verify(auditRepository).save(argThat(a -> "direct_delete".equals(a.getAction())
                        && status.equals(a.getFromStatus())));
            }
        }
    }

    @Test
    @DisplayName("删除审批开启：pending_delete 条目拒绝重复删除申请")
    void requestDeleteAlreadyPendingRejected() {
        KnowledgeItemEntity item = item();
        item.setReviewStatus("pending_delete");
        when(itemRepository.findById(100L)).thenReturn(item);
        when(reviewService.isEnabled()).thenReturn(true);
        try (MockedStatic<PermissionHelper> permission = mockStatic(PermissionHelper.class)) {
            permission.when(PermissionHelper::isAdmin).thenReturn(true);
            permission.when(PermissionHelper::getCurrentUserId).thenReturn(5L);

            TransitionResult res = useCase.requestDelete(100L);

            assertFalse(res.ok());
            assertTrue(res.message().contains("待删除审批"));
            verify(domainService, never()).deleteItem(anyLong());
            verify(reviewService, never()).transition(any(), any(), any(), any());
        }
    }

    @Test
    @DisplayName("审批未开启：任何状态直接物理删除")
    void requestDeleteWhenApprovalDisabledDirectlyDeletes() {
        KnowledgeItemEntity item = item();
        item.setReviewStatus("published");
        when(itemRepository.findById(100L)).thenReturn(item);
        when(reviewService.isEnabled()).thenReturn(false);
        try (MockedStatic<PermissionHelper> permission = mockStatic(PermissionHelper.class)) {
            permission.when(PermissionHelper::isAdmin).thenReturn(true);
            permission.when(PermissionHelper::getCurrentUserId).thenReturn(5L);

            TransitionResult res = useCase.requestDelete(100L);

            assertTrue(res.ok());
            assertEquals("deleted", res.to());
            verify(domainService).deleteItem(100L);
            verify(reviewService, never()).transition(any(), any(), any(), any());
        }
    }
}
