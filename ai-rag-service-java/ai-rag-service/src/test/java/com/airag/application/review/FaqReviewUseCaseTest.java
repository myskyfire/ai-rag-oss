package com.airag.application.review;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * FAQ 审批单测：权限判定、CAS 跃迁、驳回意见校验、待审列表越权防护。
 */
@Tag("security-regression")
class FaqReviewUseCaseTest {

    private FaqRepository faqRepository;
    private ReviewAuditRepository auditRepository;
    private KnowledgeBaseRepository kbRepository;
    private TeamAuthorizationService authorizationService;
    private CurrentIdentityProvider identityProvider;
    private FaqReviewUseCase useCase;

    @BeforeEach
    void setUp() {
        faqRepository = mock(FaqRepository.class);
        auditRepository = mock(ReviewAuditRepository.class);
        kbRepository = mock(KnowledgeBaseRepository.class);
        authorizationService = mock(TeamAuthorizationService.class);
        identityProvider = mock(CurrentIdentityProvider.class);
        useCase = new FaqReviewUseCase(faqRepository, auditRepository, kbRepository,
                authorizationService, identityProvider);
    }

    private FaqEntity faq(Long id, String status, Long teamId) {
        FaqEntity e = new FaqEntity();
        e.setId(id);
        e.setKbId(100L);
        e.setTeamId(teamId);
        e.setQuestion("如何重置密码？");
        e.setReviewStatus(status);
        e.setIsDeleted(0);
        return e;
    }

    @Test
    @DisplayName("团队管理员可审批通过 in_review 的 FAQ，并写 faq 类型审计")
    void 管理员可审批通过() {
        when(faqRepository.findById(1L)).thenReturn(faq(1L, "in_review", 10L));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        when(authorizationService.isAdminPlus(10L, 99L)).thenReturn(true);
        when(faqRepository.updateReviewStatus(1L, "in_review", "published")).thenReturn(1);

        useCase.approve(1L, "内容ok");

        verify(faqRepository).updateReviewStatus(1L, "in_review", "published");
        verify(auditRepository).save(argThat(a ->
                ReviewAuditEntity.RESOURCE_FAQ.equals(a.getResourceType())
                        && a.getItemId() == 1L && "approve".equals(a.getAction())));
    }

    @Test
    @DisplayName("普通成员审批 FAQ 被拒绝")
    void 普通成员不可审批() {
        when(faqRepository.findById(1L)).thenReturn(faq(1L, "in_review", 10L));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);
        when(authorizationService.isAdminPlus(10L, 5L)).thenReturn(false);

        assertThrows(BizException.class, () -> useCase.approve(1L, null));
        verify(faqRepository, never()).updateReviewStatus(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("驳回必须填写意见")
    void 驳回需意见() {
        when(faqRepository.findById(1L)).thenReturn(faq(1L, "in_review", 10L));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);

        assertThrows(BizException.class, () -> useCase.reject(1L, "  "));
        verify(faqRepository, never()).updateReviewStatus(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("非 in_review 状态不允许审批（防重复操作）")
    void 非待审状态拒绝() {
        when(faqRepository.findById(1L)).thenReturn(faq(1L, "published", 10L));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);

        assertThrows(BizException.class, () -> useCase.approve(1L, null));
        verify(faqRepository, never()).updateReviewStatus(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("平台超管可跨团队审批 FAQ")
    void 超管可跨团队审批() {
        when(faqRepository.findById(2L)).thenReturn(faq(2L, "in_review", 999L));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        when(identityProvider.getCurrentUserId()).thenReturn(1L);
        when(faqRepository.updateReviewStatus(2L, "in_review", "draft")).thenReturn(1);

        useCase.reject(2L, "答案不准确");

        verify(faqRepository).updateReviewStatus(2L, "in_review", "draft");
    }

    @Test
    @DisplayName("待审列表：普通成员未指定团队/KB 被拒绝")
    void 待审列表越权防护() {
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(5L);

        assertThrows(BizException.class, () -> useCase.listPending(null, null, null, 1, 20));
    }

    @Test
    @DisplayName("待审 FAQ 列表：团队管理员按团队查到本团队待审 FAQ（归属字段已落库）")
    void 团队管理员按团队查到待审FAQ() {
        Page<FaqEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(faq(1L, "in_review", 10L)));
        page.setTotal(1);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        when(faqRepository.selectPendingReviewPage(eq(10L), isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(page);

        PageVO<FaqDetailVO> result = useCase.listPending(10L, null, null, 1, 20);

        assertEquals(1, result.getTotal());
        assertEquals(1, result.getList().size());
        verify(authorizationService).requireAdminPlus(10L, 99L);
    }

    @Test
    @DisplayName("待审 FAQ 列表：团队管理员按 kb 归属团队查到待审 FAQ")
    void 团队管理员按知识库查到待审FAQ() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(100L);
        kb.setTeamId(10L);
        Page<FaqEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(faq(1L, "in_review", 10L)));
        page.setTotal(1);
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(kbRepository.findById(100L)).thenReturn(kb);
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        when(faqRepository.selectPendingReviewPage(eq(10L), eq(100L), isNull(), eq(1), eq(20)))
                .thenReturn(page);

        PageVO<FaqDetailVO> result = useCase.listPending(null, 100L, null, 1, 20);

        assertEquals(1, result.getList().size());
        assertEquals("in_review", result.getList().get(0).getReviewStatus());
        verify(authorizationService).requireAdminPlus(10L, 99L);
    }

    @Test
    @DisplayName("FAQ 审批历史按 faq 类型隔离查询")
    void 历史按类型隔离() {
        when(faqRepository.findById(1L)).thenReturn(faq(1L, "published", 10L));
        when(auditRepository.findByFaqId(1L)).thenReturn(List.of());

        useCase.history(1L);

        verify(auditRepository).findByFaqId(1L);
        verify(auditRepository, never()).findByItemId(any());
    }
}
