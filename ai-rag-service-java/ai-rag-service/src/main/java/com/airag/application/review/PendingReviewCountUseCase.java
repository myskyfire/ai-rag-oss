package com.airag.application.review;

import com.airag.application.team.TeamUseCase;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.domain.team.vo.TeamVO;
import com.airag.infrastructure.repository.AclChangeApprovalRepository;
import com.airag.infrastructure.repository.AnswerReviewRepository;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 内容审批待审数汇总：侧栏角标数据源，与审批工作台的待审队列口径保持一致。
 *
 * <p>平台超管统计全平台；非超管仅统计自己担任 owner/admin 的团队；普通成员恒为 0。
 * 逐队列复用现有分页查询的 total，不引入额外的状态判定口径，避免角标与列表不一致。</p>
 */
@Component
public class PendingReviewCountUseCase {

    private final TeamAuthorizationService authorizationService;
    private final TeamUseCase teamUseCase;
    private final KnowledgeItemRepository itemRepository;
    private final FaqRepository faqRepository;
    private final AclChangeApprovalRepository aclChangeApprovalRepository;
    private final AnswerReviewRepository answerReviewRepository;

    public PendingReviewCountUseCase(TeamAuthorizationService authorizationService,
                                     TeamUseCase teamUseCase,
                                     KnowledgeItemRepository itemRepository,
                                     FaqRepository faqRepository,
                                     AclChangeApprovalRepository aclChangeApprovalRepository,
                                     AnswerReviewRepository answerReviewRepository) {
        this.authorizationService = authorizationService;
        this.teamUseCase = teamUseCase;
        this.itemRepository = itemRepository;
        this.faqRepository = faqRepository;
        this.aclChangeApprovalRepository = aclChangeApprovalRepository;
        this.answerReviewRepository = answerReviewRepository;
    }

    public PendingReviewCountVO count() {
        PendingReviewCountVO vo = new PendingReviewCountVO();
        boolean platformAdmin = authorizationService.isPlatformAdmin();
        List<Long> managedTeamIds = platformAdmin ? null : managedTeamIds();
        if (!platformAdmin && managedTeamIds.isEmpty()) {
            return vo;
        }

        if (platformAdmin) {
            vo.setItem(countItems("in_review", null));
            vo.setDeleteRequest(countItems("pending_delete", null));
            vo.setFaq(faqRepository.selectPendingReviewPage(null, null, null, 1, 1).getTotal());
        } else {
            long item = 0;
            long deleteRequest = 0;
            long faq = 0;
            for (Long teamId : managedTeamIds) {
                item += countItems("in_review", teamId);
                deleteRequest += countItems("pending_delete", teamId);
                faq += faqRepository.selectPendingReviewPage(teamId, null, null, 1, 1).getTotal();
            }
            vo.setItem(item);
            vo.setDeleteRequest(deleteRequest);
            vo.setFaq(faq);
        }

        // 授权变更审批与答案复核队列本身不按团队过滤，仅管理员可见，与页面对应 Tab 权限一致
        vo.setAclApproval(aclChangeApprovalRepository.listByStatus("pending").size());
        vo.setAnswerReview(answerReviewRepository.count("pending"));
        vo.setTotal(vo.getItem() + vo.getFaq() + vo.getDeleteRequest()
                + vo.getAclApproval() + vo.getAnswerReview());
        return vo;
    }

    private long countItems(String reviewStatus, Long teamId) {
        return itemRepository.selectByReviewStatus(reviewStatus, teamId, null, null, 1, 1).getTotal();
    }

    private List<Long> managedTeamIds() {
        List<TeamVO> teams = teamUseCase.listMyTeams();
        if (teams == null) {
            return List.of();
        }
        return teams.stream()
                .filter(t -> "owner".equals(t.getMyRole()) || "admin".equals(t.getMyRole()))
                .map(TeamVO::getId)
                .filter(id -> id != null)
                .toList();
    }
}
