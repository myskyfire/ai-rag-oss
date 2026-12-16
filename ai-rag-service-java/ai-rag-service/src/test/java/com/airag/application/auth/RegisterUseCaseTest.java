package com.airag.application.auth;

import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegisterUseCaseTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private TeamRepository teamRepository;

    private RegisterUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new RegisterUseCase(userRepository, teamRepository, new PasswordHasher());
    }

    private RegisterUseCase.Command cmd(String username, String password) {
        RegisterUseCase.Command c = new RegisterUseCase.Command();
        c.setUsername(username);
        c.setPassword(password);
        c.setDisplayName("测试用户");
        c.setEmail("test@example.com");
        return c;
    }

    @Test
    void shouldCreateUserAndPersonalTeam() {
        // 查重返回 0
        when(userRepository.selectCount(any(LambdaQueryWrapper.class))).thenReturn(0L);
        // insert 时模拟自增 ID
        doAnswer(inv -> {
            UserEntity u = inv.getArgument(0);
            u.setId(1001L);
            return u;
        }).when(userRepository).insert(any(UserEntity.class));
        // 团队 insert 时设置 ID
        doAnswer(inv -> {
            TeamEntity t = inv.getArgument(0);
            t.setId(2001L);
            return t;
        }).when(teamRepository).insert(any(TeamEntity.class));

        UserEntity created = useCase.register(cmd("alice", "password123"));

        assertEquals("alice", created.getUserName());
        assertEquals("alice", created.getUserCode());
        assertEquals("测试用户", created.getDisplayName());
        assertEquals("test@example.com", created.getEmail());
        assertEquals("active", created.getStatus());
        assertEquals(2001L, created.getTeamId());
        assertNotNull(created.getPasswordHash());
        assertTrue(created.getPasswordHash().startsWith("pbkdf2$"));
        assertTrue(new PasswordHasher().verify("password123", created.getPasswordHash()));

        // 团队创建 + owner 成员
        ArgumentCaptor<TeamEntity> teamCap = ArgumentCaptor.forClass(TeamEntity.class);
        verify(teamRepository).insert(teamCap.capture());
        TeamEntity team = teamCap.getValue();
        assertEquals("测试用户的个人空间", team.getTeamName());
        assertEquals(1001L, team.getOwnerId());
        assertEquals("active", team.getStatus());
        assertTrue(team.getTeamCode().startsWith("personal-"));

        ArgumentCaptor<TeamMemberEntity> memberCap = ArgumentCaptor.forClass(TeamMemberEntity.class);
        verify(teamRepository).join(memberCap.capture());
        TeamMemberEntity owner = memberCap.getValue();
        assertEquals(2001L, owner.getTeamId());
        assertEquals(1001L, owner.getUserId());
        assertEquals("owner", owner.getMemberRole());
        assertEquals("active", owner.getStatus());

        // 回填 teamId 到用户表
        verify(userRepository).updateById(created);
    }

    @Test
    void shouldRejectDuplicateUsername() {
        when(userRepository.selectCount(any(LambdaQueryWrapper.class))).thenReturn(1L);
        assertThrows(BizException.class, () -> useCase.register(cmd("alice", "password123")));
        verify(userRepository, never()).insert(any());
        verify(teamRepository, never()).insert(any());
    }

    @Test
    void shouldRejectInvalidUsername() {
        assertThrows(BizException.class, () -> useCase.register(cmd("ab", "password123")));
        assertThrows(BizException.class, () -> useCase.register(cmd("bad name!", "password123")));
        verify(userRepository, never()).insert(any());
    }

    @Test
    void shouldRejectShortPassword() {
        assertThrows(BizException.class, () -> useCase.register(cmd("alice", "12345")));
        verify(userRepository, never()).insert(any());
    }

    @Test
    void shouldDefaultDisplayNameToUsername() {
        when(userRepository.selectCount(any(LambdaQueryWrapper.class))).thenReturn(0L);
        doAnswer(inv -> { ((UserEntity) inv.getArgument(0)).setId(1002L); return inv.getArgument(0); })
                .when(userRepository).insert(any(UserEntity.class));
        doAnswer(inv -> { ((TeamEntity) inv.getArgument(0)).setId(2002L); return inv.getArgument(0); })
                .when(teamRepository).insert(any(TeamEntity.class));

        RegisterUseCase.Command c = new RegisterUseCase.Command();
        c.setUsername("bob");
        c.setPassword("password123");
        c.setDisplayName(null);
        c.setEmail("bob@example.com");

        UserEntity created = useCase.register(c);
        assertEquals("bob", created.getDisplayName());
        assertEquals("bob@example.com", created.getEmail());
    }

    @Test
    void shouldRejectMissingOrInvalidEmail() {
        RegisterUseCase.Command missing = cmd("alice", "password123");
        missing.setEmail(null);
        assertThrows(BizException.class, () -> useCase.register(missing));

        RegisterUseCase.Command invalid = cmd("alice", "password123");
        invalid.setEmail("not-an-email");
        assertThrows(BizException.class, () -> useCase.register(invalid));

        verify(userRepository, never()).insert(any());
        verify(teamRepository, never()).insert(any());
    }
}
