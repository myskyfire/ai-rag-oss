package com.airag.application.faq;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.enums.MemberRole;
import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.service.FaqDomainService;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.review.TeamReviewPolicyService;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * FAQ 创建判态单测：不信任前端 reviewStatus，按团队策略 + 登录身份决定初始值。
 */
class FaqUseCaseReviewTest {

    private FaqDomainService faqDomainService;
    private FaqNegativeGenerator faqNegativeGenerator;
    private TeamReviewPolicyService reviewPolicyService;
    private KnowledgeBaseRepository kbRepository;
    private ReviewAuditRepository auditRepository;
    private CurrentIdentityProvider identityProvider;
    private FaqUseCase useCase;

    @BeforeEach
    void setUp() {
        faqDomainService = mock(FaqDomainService.class);
        faqNegativeGenerator = mock(FaqNegativeGenerator.class);
        reviewPolicyService = mock(TeamReviewPolicyService.class);
        kbRepository = mock(KnowledgeBaseRepository.class);
        auditRepository = mock(ReviewAuditRepository.class);
        identityProvider = mock(CurrentIdentityProvider.class);
        useCase = new FaqUseCase(faqDomainService, faqNegativeGenerator, reviewPolicyService,
                kbRepository, auditRepository, identityProvider);
    }

    private CreateFaqCommand command() {
        CreateFaqCommand c = new CreateFaqCommand();
        c.setKbId(100L);
        c.setQuestion("问题？");
        c.setAnswer("答案");
        c.setReviewStatus("published"); // 前端试图直接传 published 绕过审批
        return c;
    }

    @Test
    @DisplayName("普通成员创建 FAQ：即使前端传 published 也被改为 in_review")
    void 成员创建进待审() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setTeamId(10L);
        when(kbRepository.findById(100L)).thenReturn(kb);
        when(reviewPolicyService.resolveInitialStatus(10L)).thenReturn(
                new TeamReviewPolicyService.InitialStatus("in_review", false, MemberRole.MEMBER));
        FaqDetailVO vo = new FaqDetailVO();
        vo.setId(1L);
        when(faqDomainService.create(any())).thenReturn(vo);

        useCase.create(command());

        // 团队归属取自知识库，待审列表按 kb_faq.team_id 过滤才能命中
        verify(faqDomainService).create(argThat(c -> "in_review".equals(c.getReviewStatus())
                && Long.valueOf(10L).equals(c.getTeamId())));
        verify(auditRepository, never()).save(any());
    }

    @Test
    @DisplayName("管理员创建 FAQ：published 且写 admin_bypass 审计")
    void 管理员创建豁免审计() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setTeamId(10L);
        when(kbRepository.findById(100L)).thenReturn(kb);
        when(reviewPolicyService.resolveInitialStatus(10L)).thenReturn(
                new TeamReviewPolicyService.InitialStatus("published", true, MemberRole.ADMIN));
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        FaqDetailVO vo = new FaqDetailVO();
        vo.setId(2L);
        when(faqDomainService.create(any())).thenReturn(vo);

        useCase.create(command());

        verify(faqDomainService).create(argThat(c -> "published".equals(c.getReviewStatus())
                && Long.valueOf(10L).equals(c.getTeamId())
                && Long.valueOf(99L).equals(c.getCreatedBy())));
        verify(auditRepository).save(argThat(a ->
                ReviewAuditEntity.RESOURCE_FAQ.equals(a.getResourceType())
                        && "admin_bypass".equals(a.getAction())
                        && a.getItemId() == 2L));
    }

    @Test
    @DisplayName("更新 FAQ 时强制清除前端传入的 reviewStatus，防绕过")
    void 更新不得改审批态() {
        UpdateFaqCommand c = new UpdateFaqCommand();
        c.setFaqId(1L);
        c.setReviewStatus("published");
        when(faqDomainService.update(any())).thenReturn(new FaqDetailVO());

        useCase.update(c);

        verify(faqDomainService).update(argThat(cmd -> cmd.getReviewStatus() == null));
    }
}
