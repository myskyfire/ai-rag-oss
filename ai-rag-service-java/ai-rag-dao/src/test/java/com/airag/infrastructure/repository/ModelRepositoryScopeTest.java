package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.mapper.ModelMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * 模型归属作用域优先级测试。
 *
 * <p>核心安全不变量：同名 modelCode 在 全局/团队级/用户私有 三处并存时，
 * 必须按 私有 > 团队 > 全局 选中当前作用域的那一条，团队间不串 Key。</p>
 */
class ModelRepositoryScopeTest {

    private final ModelRepository repository = new ModelRepository(mock(ModelMapper.class), null);

    @Test
    void userPrivateWinsOverTeamAndGlobal() {
        var scope = new ModelRepository.ModelScope(false, 100L, 7L);
        List<ModelEntity> candidates = List.of(
                model(1L, 0L, 0L, "global-key"),
                model(2L, 100L, 0L, "team-key"),
                model(3L, 100L, 7L, "private-key"));

        ModelEntity picked = repository.pickBest(candidates, scope);

        assertEquals("private-key", picked.getApiKeyRef());
    }

    @Test
    void teamLevelWinsOverGlobalWhenNoPrivate() {
        var scope = new ModelRepository.ModelScope(false, 100L, 7L);
        List<ModelEntity> candidates = List.of(
                model(1L, 0L, 0L, "global-key"),
                model(2L, 100L, 0L, "team-key"),
                // 别人的私有模型虽在候选里（实际 SQL 不该返回，这里验证优先级兜底）
                model(3L, 100L, 999L, "other-user-key"));

        ModelEntity picked = repository.pickBest(candidates, scope);

        assertEquals("team-key", picked.getApiKeyRef());
    }

    @Test
    void otherTeamPrivateDoesNotWinOverOwnTeam() {
        var scope = new ModelRepository.ModelScope(false, 100L, 7L);
        List<ModelEntity> candidates = List.of(
                model(2L, 200L, 7L, "other-team-private"),
                model(3L, 100L, 0L, "own-team"));

        ModelEntity picked = repository.pickBest(candidates, scope);

        // 200 团队不是当前团队，优先级应低于本团队
        assertEquals("own-team", picked.getApiKeyRef());
    }

    @Test
    void noContextFallsBackToGlobal() {
        var scope = ModelRepository.ModelScope.system();
        List<ModelEntity> candidates = List.of(
                model(2L, 100L, 0L, "team-key"),
                model(1L, 0L, 0L, "global-key"));

        ModelEntity picked = repository.pickBest(candidates, scope);

        assertEquals("global-key", picked.getApiKeyRef());
    }

    @Test
    void adminPrefersGlobal() {
        var scope = ModelRepository.ModelScope.adminScope();
        List<ModelEntity> candidates = List.of(
                model(3L, 100L, 7L, "private-key"),
                model(1L, 0L, 0L, "global-key"));

        ModelEntity picked = repository.pickBest(candidates, scope);

        assertEquals("global-key", picked.getApiKeyRef());
    }

    @Test
    void emptyCandidatesReturnNull() {
        var scope = new ModelRepository.ModelScope(false, 100L, 7L);
        assertNull(repository.pickBest(List.of(), scope));
    }

    private ModelEntity model(Long id, Long teamId, Long userId, String keyRef) {
        ModelEntity m = new ModelEntity();
        m.setId(id);
        m.setTeamId(teamId);
        m.setUserId(userId);
        m.setApiKeyRef(keyRef);
        m.setSortOrder(0);
        return m;
    }
}
