package com.airag.domain.identity.service;

import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * A6：离职生命周期回收测试。
 */
class OffboardingUseCaseTest {

    private final UserRepository users = mock(UserRepository.class);
    private final ApiKeyRepository keys = mock(ApiKeyRepository.class);
    private final TeamRepository teams = mock(TeamRepository.class);
    private final OffboardingUseCase useCase = new OffboardingUseCase(users, keys, teams);

    private UserEntity activeUser() {
        UserEntity u = new UserEntity();
        u.setId(1L);
        u.setStatus("active");
        return u;
    }

    private TeamMemberEntity membership(long teamId, String role) {
        TeamMemberEntity m = new TeamMemberEntity();
        m.setTeamId(teamId);
        m.setUserId(1L);
        m.setMemberRole(role);
        m.setStatus("active");
        return m;
    }

    @Test
    void 离职执行三类回收() {
        when(users.findById(1L)).thenReturn(activeUser());
        ApiKeyEntity k = new ApiKeyEntity();
        k.setId(10L);
        when(keys.findByUserId(1L)).thenReturn(List.of(k));
        TeamEntity t = new TeamEntity();
        t.setId(100L);
        when(teams.listByUser(1L)).thenReturn(List.of(t));
        when(teams.findMembership(100L, 1L)).thenReturn(membership(100L, "member"));

        OffboardingUseCase.OffboardResult r = useCase.offboard(1L);

        assertTrue(r.accountDisabled());
        assertEquals(1, r.apiKeysRevoked());
        assertEquals(1, r.teamsLeft());
        assertTrue(r.ownerTeamsSkipped().isEmpty());
        verify(users).updateById(any(UserEntity.class));
        verify(keys).revoke(10L);
        verify(teams).leave(100L, 1L);
    }

    @Test
    void owner团队跳过退出避免无主() {
        when(users.findById(1L)).thenReturn(activeUser());
        when(keys.findByUserId(1L)).thenReturn(List.of());
        TeamEntity t = new TeamEntity();
        t.setId(200L);
        when(teams.listByUser(1L)).thenReturn(List.of(t));
        when(teams.findMembership(200L, 1L)).thenReturn(membership(200L, "owner"));

        OffboardingUseCase.OffboardResult r = useCase.offboard(1L);

        assertEquals(0, r.teamsLeft());
        assertEquals(List.of(200L), r.ownerTeamsSkipped());
        verify(teams, never()).leave(anyLong(), anyLong());
    }

    @Test
    void 重复离职幂等不重复停用账号() {
        UserEntity inactive = activeUser();
        inactive.setStatus("inactive");
        when(users.findById(1L)).thenReturn(inactive);
        when(keys.findByUserId(1L)).thenReturn(List.of());
        when(teams.listByUser(1L)).thenReturn(List.of());

        OffboardingUseCase.OffboardResult r = useCase.offboard(1L);

        assertFalse(r.accountDisabled(), "已停用则不再重复停用");
        verify(users, never()).updateById(any());
    }
}
