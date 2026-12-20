package com.airag.domain.team.service;

import com.airag.common.exception.BizException;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamInviteEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 个人空间不可拉人的规则回归：个人团队不能生成邀请码，也不能通过邀请码把外人拉进来。
 */
@ExtendWith(MockitoExtension.class)
class TeamDomainServiceTest {

    @Mock
    private TeamRepository teamRepository;
    @Mock
    private UnifiedIdentityProvider identityProvider;
    @Mock
    private TeamAuthorizationService authorizationService;
    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private TeamDomainService service;

    @Test
    void 个人空间不能生成邀请码() {
        TeamEntity personal = 团队(7L, "personal-123456");
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(teamRepository.findById(7L)).thenReturn(personal);

        assertThrows(BizException.class, () -> service.createInvite(7L, new com.airag.domain.team.dto.CreateTeamInviteCommand()));

        verify(teamRepository, never()).insertInvite(any(TeamInviteEntity.class));
    }

    @Test
    void 协作团队可以正常生成邀请码() {
        TeamEntity team = 团队(100L, "team-abcdef");
        when(identityProvider.getCurrentUserId()).thenReturn(42L);
        when(teamRepository.findById(100L)).thenReturn(team);
        when(teamRepository.insertInvite(any(TeamInviteEntity.class))).thenAnswer(invocation -> {
            TeamInviteEntity entity = invocation.getArgument(0);
            entity.setId(1L);
            return entity;
        });

        service.createInvite(100L, new com.airag.domain.team.dto.CreateTeamInviteCommand());

        verify(teamRepository).insertInvite(any(TeamInviteEntity.class));
    }

    @Test
    void 存量邀请码指向个人空间时拒绝加入() {
        TeamEntity personal = 团队(7L, "personal-123456");
        TeamInviteEntity invite = 邀请(7L);
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        when(teamRepository.findInviteByCode("CODE123")).thenReturn(invite);
        when(teamRepository.findById(7L)).thenReturn(personal);

        assertThrows(BizException.class, () -> service.joinByInvite(加入命令("CODE123")));

        verify(teamRepository, never()).join(any());
    }

    @Test
    void 协作团队邀请码可正常加入() {
        TeamEntity team = 团队(100L, "team-abcdef");
        TeamInviteEntity invite = 邀请(100L);
        when(identityProvider.getCurrentUserId()).thenReturn(99L);
        when(teamRepository.findInviteByCode("CODE123")).thenReturn(invite);
        when(teamRepository.findById(100L)).thenReturn(team);
        when(teamRepository.isActiveMember(100L, 99L)).thenReturn(false);

        service.joinByInvite(加入命令("CODE123"));

        verify(teamRepository).join(any());
    }

    private TeamEntity 团队(Long id, String code) {
        TeamEntity team = new TeamEntity();
        team.setId(id);
        team.setTeamCode(code);
        team.setStatus("active");
        team.setOwnerId(42L);
        return team;
    }

    private TeamInviteEntity 邀请(Long teamId) {
        TeamInviteEntity invite = new TeamInviteEntity();
        invite.setId(1L);
        invite.setTeamId(teamId);
        invite.setInviteCode("CODE123");
        invite.setStatus("active");
        invite.setUsedCount(0);
        invite.setMaxUses(0);
        return invite;
    }

    private com.airag.domain.team.dto.JoinTeamByInviteCommand 加入命令(String code) {
        com.airag.domain.team.dto.JoinTeamByInviteCommand command =
                new com.airag.domain.team.dto.JoinTeamByInviteCommand();
        command.setInviteCode(code);
        return command;
    }
}
