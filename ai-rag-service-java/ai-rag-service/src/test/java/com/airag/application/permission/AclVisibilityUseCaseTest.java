package com.airag.application.permission;

import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * B9：权限可视化主体名称富化测试。
 */
class AclVisibilityUseCaseTest {

    private final AclRuleUseCase acl = mock(AclRuleUseCase.class);
    private final UserRepository users = mock(UserRepository.class);
    private final TeamRepository teams = mock(TeamRepository.class);
    private final AclVisibilityUseCase useCase = new AclVisibilityUseCase(acl, users, teams);

    private Map<String, Object> rule(String subjectType, Long subjectId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subjectType", subjectType);
        m.put("subjectId", subjectId);
        m.put("effectType", "allow");
        return m;
    }

    @Test
    void 富化用户与团队主体名称() {
        when(acl.list("kb", 1L)).thenReturn(List.of(rule("user", 10L), rule("team", 20L)));
        UserEntity u = new UserEntity();
        u.setDisplayName("张三");
        when(users.findById(10L)).thenReturn(u);
        TeamEntity t = new TeamEntity();
        t.setTeamName("研发部");
        when(teams.findById(20L)).thenReturn(t);

        List<Map<String, Object>> result = useCase.listGrantees("kb", 1L);

        assertEquals(2, result.size());
        assertEquals("张三", result.get(0).get("subjectName"));
        assertEquals("研发部", result.get(1).get("subjectName"));
        assertEquals("allow", result.get(0).get("effectType"), "保留原规则字段");
    }

    @Test
    void 主体找不到时名称为空但不丢失规则() {
        when(acl.list("kb", 1L)).thenReturn(List.of(rule("user", 999L)));
        when(users.findById(999L)).thenReturn(null);

        List<Map<String, Object>> result = useCase.listGrantees("kb", 1L);

        assertEquals(1, result.size());
        assertNull(result.get(0).get("subjectName"));
    }
}
