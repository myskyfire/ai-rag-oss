package com.airag.application.team;

import com.airag.domain.team.dto.CreateTeamCommand;
import com.airag.domain.team.dto.CreateTeamInviteCommand;
import com.airag.domain.team.dto.JoinTeamByInviteCommand;
import com.airag.domain.review.TeamReviewPolicyService;
import com.airag.domain.team.dto.TransferOwnerCommand;
import com.airag.domain.team.dto.UpdateMemberRoleCommand;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.domain.team.service.TeamDomainService;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.team.vo.TeamInviteVO;
import com.airag.domain.team.vo.TeamMemberVO;
import com.airag.domain.team.vo.TeamVO;
import java.util.List;
import org.springframework.stereotype.Component;

/** 团队应用层用例。 */
@Component
public class TeamUseCase {

    private final TeamDomainService teamDomainService;
    private final TeamReviewPolicyService reviewPolicyService;
    private final TeamAuthorizationService authorizationService;
    private final CurrentIdentityProvider identityProvider;

    public TeamUseCase(TeamDomainService teamDomainService,
                       TeamReviewPolicyService reviewPolicyService,
                       TeamAuthorizationService authorizationService,
                       CurrentIdentityProvider identityProvider) {
        this.teamDomainService = teamDomainService;
        this.reviewPolicyService = reviewPolicyService;
        this.authorizationService = authorizationService;
        this.identityProvider = identityProvider;
    }

    public TeamVO create(CreateTeamCommand command) {
        return teamDomainService.create(command);
    }

    public void leave(Long teamId) {
        teamDomainService.leave(teamId);
    }

    public List<TeamVO> listMyTeams() {
        return teamDomainService.listMyTeams();
    }

    public TeamVO get(Long teamId) {
        return teamDomainService.get(teamId);
    }

    public List<TeamMemberVO> listMembers(Long teamId) {
        return teamDomainService.listMembers(teamId);
    }

    public TeamInviteVO createInvite(Long teamId, CreateTeamInviteCommand command) {
        return teamDomainService.createInvite(teamId, command);
    }

    public List<TeamInviteVO> listInvites(Long teamId) {
        return teamDomainService.listInvites(teamId);
    }

    public void disableInvite(Long teamId, Long inviteId) {
        teamDomainService.disableInvite(teamId, inviteId);
    }

    public TeamVO joinByInvite(JoinTeamByInviteCommand command) {
        return teamDomainService.joinByInvite(command);
    }

    public boolean isCurrentUserMember(Long teamId) {
        return teamDomainService.isCurrentUserMember(teamId);
    }

    // ==================== 角色管理（V1.4 四档） ====================

    public void updateMemberRole(Long teamId, Long targetUserId, UpdateMemberRoleCommand command) {
        teamDomainService.updateMemberRole(teamId, targetUserId, command);
    }

    public void removeMember(Long teamId, Long targetUserId) {
        teamDomainService.removeMember(teamId, targetUserId);
    }

    public void appointAdmin(Long teamId, Long targetUserId) {
        teamDomainService.appointAdmin(teamId, targetUserId);
    }

    public void revokeAdmin(Long teamId, Long targetUserId) {
        teamDomainService.revokeAdmin(teamId, targetUserId);
    }

    public void transferOwner(Long teamId, TransferOwnerCommand command) {
        teamDomainService.transferOwnership(teamId, command);
    }

    // ==================== 团队审批策略（V1.4） ====================

    /** 查团队审批开关（默认开）。 */
    public boolean isReviewRequired(Long teamId) {
        return reviewPolicyService.isReviewRequired(teamId);
    }

    /** 设置团队审批开关（仅 ADMIN+）。 */
    public void setReviewRequired(Long teamId, boolean required) {
        authorizationService.requireAdminPlus(teamId, identityProvider.getCurrentUserId());
        reviewPolicyService.setReviewRequired(teamId, required);
    }
}
