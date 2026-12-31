package com.airag.application.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.airag.application.team.TeamUseCase;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.domain.team.vo.TeamVO;
import com.airag.infrastructure.entity.AclChangeApprovalEntity;
import com.airag.infrastructure.repository.AclChangeApprovalRepository;
import com.airag.infrastructure.repository.AnswerReviewRepository;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 待审数汇总口径：平台超管全平台、团队管理员限所管团队、普通成员恒为 0。 */
class PendingReviewCountUseCaseTest {

    private TeamAuthorizationService authorizationService;
    private TeamUseCase teamUseCase;
    private KnowledgeItemRepository itemRepository;
    private FaqRepository faqRepository;
    private AclChangeApprovalRepository aclChangeApprovalRepository;
    private AnswerReviewRepository answerReviewRepository;
    private PendingReviewCountUseCase useCase;

    @BeforeEach
    void setUp() {
        authorizationService = Mockito.mock(TeamAuthorizationService.class);
        teamUseCase = Mockito.mock(TeamUseCase.class);
        itemRepository = Mockito.mock(KnowledgeItemRepository.class);
        faqRepository = Mockito.mock(FaqRepository.class);
        aclChangeApprovalRepository = Mockito.mock(AclChangeApprovalRepository.class);
        answerReviewRepository = Mockito.mock(AnswerReviewRepository.class);
        useCase = new PendingReviewCountUseCase(authorizationService, teamUseCase, itemRepository,
                faqRepository, aclChangeApprovalRepository, answerReviewRepository);
    }

    @Test
    void platformAdminCountsAllQueues() {
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        when(itemRepository.selectByReviewStatus(eq("in_review"), isNull(), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(2));
        when(itemRepository.selectByReviewStatus(eq("pending_delete"), isNull(), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(1));
        when(faqRepository.selectPendingReviewPage(isNull(), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(3));
        when(aclChangeApprovalRepository.listByStatus("pending"))
                .thenReturn(List.of(new AclChangeApprovalEntity(), new AclChangeApprovalEntity()));
        when(answerReviewRepository.count("pending")).thenReturn(4L);

        PendingReviewCountVO vo = useCase.count();
        assertEquals(2, vo.getItem());
        assertEquals(3, vo.getFaq());
        assertEquals(1, vo.getDeleteRequest());
        assertEquals(2, vo.getAclApproval());
        assertEquals(4, vo.getAnswerReview());
        assertEquals(12, vo.getTotal());
    }

    @Test
    void teamAdminCountsOnlyManagedTeams() {
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(teamUseCase.listMyTeams()).thenReturn(List.of(
                teamOf(1L, "owner"), teamOf(2L, "admin"), teamOf(3L, "member")));
        when(itemRepository.selectByReviewStatus(eq("in_review"), eq(1L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(2));
        when(itemRepository.selectByReviewStatus(eq("in_review"), eq(2L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(1));
        when(itemRepository.selectByReviewStatus(eq("pending_delete"), eq(1L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(0));
        when(itemRepository.selectByReviewStatus(eq("pending_delete"), eq(2L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(0));
        when(faqRepository.selectPendingReviewPage(eq(1L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(1));
        when(faqRepository.selectPendingReviewPage(eq(2L), isNull(), isNull(), eq(1), eq(1)))
                .thenReturn(pageOf(0));
        when(aclChangeApprovalRepository.listByStatus("pending")).thenReturn(List.of());
        when(answerReviewRepository.count("pending")).thenReturn(0L);

        PendingReviewCountVO vo = useCase.count();
        assertEquals(3, vo.getItem());
        assertEquals(1, vo.getFaq());
        assertEquals(0, vo.getDeleteRequest());
        assertEquals(4, vo.getTotal());
        Mockito.verify(itemRepository, Mockito.never())
                .selectByReviewStatus(eq("in_review"), eq(3L), isNull(), isNull(), eq(1), eq(1));
    }

    @Test
    void ordinaryMemberGetsZeroWithoutQueryingQueues() {
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(teamUseCase.listMyTeams()).thenReturn(List.of(teamOf(3L, "member")));

        PendingReviewCountVO vo = useCase.count();
        assertEquals(0, vo.getTotal());
        verifyNoInteractions(itemRepository, faqRepository, aclChangeApprovalRepository, answerReviewRepository);
    }

    private static <T> Page<T> pageOf(long total) {
        Page<T> page = new Page<>(1, 1);
        page.setTotal(total);
        return page;
    }

    private static TeamVO teamOf(Long id, String role) {
        TeamVO vo = new TeamVO();
        vo.setId(id);
        vo.setMyRole(role);
        return vo;
    }
}
