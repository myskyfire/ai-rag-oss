package com.airag.infrastructure.repository;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.mapper.ModelMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 模型来源过滤与同名多源解析优先级测试。
 *
 * <p>trial（平台试用池）与 team（团队自带模型）是两套独立命名空间，
 * 同 modelCode 可能共存；列表需按 source 收窄，解析需 trial 全局优于 team 全局，
 * 同时保持「私有 > 团队级 > 全局」的归属隔离不被破坏。</p>
 */
class ModelRepositorySourcePriorityTest {

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ModelEntity.class);
    }

    private final ModelMapper modelMapper = mock(ModelMapper.class);
    private final CurrentIdentityProvider identityProvider = mock(CurrentIdentityProvider.class);
    private final ModelRepository repository = new ModelRepository(modelMapper, identityProvider);

    @SuppressWarnings({"unchecked", "rawtypes"})
    private LambdaQueryWrapper<ModelEntity> captureSelectList() {
        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(modelMapper).selectList(captor.capture());
        return captor.getValue();
    }

    private static ModelEntity model(long id, Long teamId, Long userId, String source, String code) {
        ModelEntity entity = new ModelEntity();
        entity.setId(id);
        entity.setTeamId(teamId);
        entity.setUserId(userId);
        entity.setSource(source);
        entity.setModelCode(code);
        entity.setModelType("embedding");
        entity.setIsEnabled(1);
        entity.setSortOrder(0);
        return entity;
    }

    @Test
    void findAllEnabledNarrowsBySource() {
        when(modelMapper.selectList(any())).thenReturn(new java.util.ArrayList<>());

        repository.findAllEnabled(ModelRepository.ModelScope.adminScope(), "team");

        LambdaQueryWrapper<ModelEntity> wrapper = captureSelectList();
        assertTrue(wrapper.getSqlSegment().contains("source = "), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue("team"));
    }

    @Test
    void findByTypeNarrowsBySource() {
        when(modelMapper.selectList(any())).thenReturn(new java.util.ArrayList<>());

        repository.findByType("llm", ModelRepository.ModelScope.adminScope(), "trial");

        LambdaQueryWrapper<ModelEntity> wrapper = captureSelectList();
        assertTrue(wrapper.getSqlSegment().contains("model_type = "), wrapper.getSqlSegment());
        assertTrue(wrapper.getSqlSegment().contains("source = "), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue("trial"));
    }

    @Test
    void sameCodePrefersTrialOverLegacyTeamGlobal() {
        ModelEntity legacyTeam = model(1L, 0L, 0L, "team", "shared-embed");
        ModelEntity trial = model(2L, 0L, 0L, "trial", "shared-embed");
        when(modelMapper.selectList(any())).thenReturn(List.of(legacyTeam, trial));

        ModelEntity resolved = repository.findByCode("shared-embed", ModelRepository.ModelScope.adminScope());

        assertEquals(2L, resolved.getId());
        assertEquals("trial", resolved.getSource());
    }

    @Test
    void teamOwnModelStillBeatsTrialGlobal() {
        ModelEntity trial = model(1L, 0L, 0L, "trial", "shared-embed");
        ModelEntity teamOwn = model(2L, 42L, 0L, "team", "shared-embed");
        when(modelMapper.selectList(any())).thenReturn(List.of(trial, teamOwn));

        ModelEntity resolved = repository.findByCode("shared-embed",
                new ModelRepository.ModelScope(false, 42L, 7L));

        assertEquals(2L, resolved.getId());
        assertEquals("team", resolved.getSource());
    }

    @Test
    void trialGlobalBeatsLegacyTeamGlobalForTeamMember() {
        ModelEntity legacyTeam = model(1L, 0L, 0L, "team", "shared-embed");
        ModelEntity trial = model(2L, 0L, 0L, "trial", "shared-embed");
        when(modelMapper.selectList(any())).thenReturn(List.of(legacyTeam, trial));

        ModelEntity resolved = repository.findByCode("shared-embed",
                new ModelRepository.ModelScope(false, 42L, 7L));

        assertEquals(2L, resolved.getId());
        assertEquals("trial", resolved.getSource());
    }
}
