package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.mapper.ModelMapper;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 模型注册表仓储。
 *
 * <p>归属隔离（V1.32.0）：模型与 API Key 按 (team_id, user_id) 归属，团队间不共用凭证。
 * 所有查询默认按当前登录用户的可见作用域过滤，写入自动打上当前作用域。</p>
 *
 * <p>可见作用域规则（优先级从高到低）：</p>
 * <ol>
 *   <li>用户私有：team_id=当前团队 AND user_id=当前用户</li>
 *   <li>团队级：team_id=当前团队 AND user_id=0</li>
 *   <li>全局（历史兼容）：team_id=0 AND user_id=0</li>
 * </ol>
 *
 * <p>无登录上下文（异步任务/系统内部调用）时 PermissionHelper 返回 null，此时查全局作用域，
 * 保证定时任务与历史数据照常工作。admin 不受归属限制，可见全部。</p>
 */
@Repository
public class ModelRepository {

    private final ModelMapper modelMapper;
    private final CurrentIdentityProvider identityProvider;

    public ModelRepository(ModelMapper modelMapper,
                           @Autowired(required = false) CurrentIdentityProvider identityProvider) {
        this.modelMapper = modelMapper;
        this.identityProvider = identityProvider;
    }

    /**
     * 当前模型作用域。
     *
     * @param admin        是否管理员（不受归属限制）
     * @param teamId       当前团队 ID（无上下文时为 null）
     * @param userId       当前用户 ID（无上下文时为 null）
     */
    public record ModelScope(boolean admin, Long teamId, Long userId) {
        /** 无登录上下文：只查全局作用域 */
        public static ModelScope system() {
            return new ModelScope(false, null, null);
        }

        /** 管理员：不过滤（方法名避开组件 accessor admin()） */
        public static ModelScope adminScope() {
            return new ModelScope(true, null, null);
        }
    }

    /** 从当前身份上下文解析作用域；无上下文回退为 system（查全局）。 */
    public ModelScope currentScope() {
        if (identityProvider == null) {
            return ModelScope.system();
        }
        if (identityProvider.isAdmin()) {
            return ModelScope.adminScope();
        }
        return new ModelScope(false, identityProvider.getCurrentTeamId(), identityProvider.getCurrentUserId());
    }

    /**
     * 给查询加上可见作用域条件。
     *
     * <p>admin 不加任何条件（全部可见）；无 team 上下文只放行全局；
     * 有 team 上下文放行 全局 + 团队级 + 本人私有。</p>
     */
    private LambdaQueryWrapper<ModelEntity> applyVisibility(LambdaQueryWrapper<ModelEntity> wrapper, ModelScope scope) {
        if (scope.admin()) {
            return wrapper;
        }
        if (scope.teamId() == null) {
            // 无上下文：只查全局（历史数据 + 系统模型）
            wrapper.and(w -> w.eq(ModelEntity::getTeamId, 0L).eq(ModelEntity::getUserId, 0L));
            return wrapper;
        }
        wrapper.and(w -> w
                // 全局
                .and(g -> g.eq(ModelEntity::getTeamId, 0L).eq(ModelEntity::getUserId, 0L))
                .or()
                // 团队级
                .and(t -> t.eq(ModelEntity::getTeamId, scope.teamId()).eq(ModelEntity::getUserId, 0L))
                .or(o -> o
                        // 本人私有
                        .eq(ModelEntity::getTeamId, scope.teamId())
                        .eq(ModelEntity::getUserId, scope.userId() == null ? -1L : scope.userId())));
        return wrapper;
    }

    /**
     * 按可见性优先级排序：用户私有 > 团队级 > 全局。
     *
     * <p>在 Java 侧排序（结果集很小），避免依赖数据库 CASE 表达式方言。</p>
     */
    ModelEntity pickBest(List<ModelEntity> candidates, ModelScope scope) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        if (scope.admin() || scope.teamId() == null) {
            // admin / 无上下文：优先全局；同名全局模型 trial 池优于 team 池历史配置
            return candidates.stream()
                    .min(Comparator.comparingInt((ModelEntity m) -> isGlobal(m) ? globalSourceRank(m) : 10)
                            .thenComparing(m -> m.getSortOrder() == null ? Integer.MAX_VALUE : m.getSortOrder())
                            .thenComparing(ModelEntity::getId))
                    .orElse(null);
        }
        return candidates.stream()
                .min(Comparator.comparingInt((ModelEntity m) -> priority(m, scope))
                        .thenComparing(m -> m.getSortOrder() == null ? Integer.MAX_VALUE : m.getSortOrder())
                        .thenComparing(ModelEntity::getId))
                .orElse(null);
    }

    /** 同归属下 trial 全局优先于 team 全局历史配置，保证试用量能正确归因。 */
    private int globalSourceRank(ModelEntity m) {
        return "trial".equals(m.getSource()) ? 0 : 1;
    }

    private int priority(ModelEntity m, ModelScope scope) {
        // 全局：trial 池优于 team 池历史配置，但仍低于本团队自带 Key
        if (isGlobal(m)) return "trial".equals(m.getSource()) ? 3 : 4;
        // 用户私有：必须团队和用户都匹配才算最高优先级（防止跨团队私有模型串 Key）
        if (m.getUserId() != null && m.getUserId() > 0
                && java.util.Objects.equals(m.getTeamId(), scope.teamId())
                && java.util.Objects.equals(m.getUserId(), scope.userId())) return 1;
        // 团队级：团队匹配且 user_id=0
        if (java.util.Objects.equals(m.getTeamId(), scope.teamId())
                && (m.getUserId() == null || m.getUserId() == 0L)) return 2;
        return 5; // 其它团队/陌生归属（正常不会出现在候选里，兜底降最低）
    }

    private boolean isGlobal(ModelEntity m) {
        return (m.getTeamId() == null || m.getTeamId() == 0L)
                && (m.getUserId() == null || m.getUserId() == 0L);
    }

    // ══════════════════ 带作用域的查询（运行时解析用）══════════════════

    /** 查询所有可见且启用的模型（当前作用域），按优先级+排序。 */
    public List<ModelEntity> findAllEnabled(ModelScope scope) {
        return findAllEnabled(scope, null);
    }

    /** 查询所有可见且启用的模型，可按 source（team / trial）收窄。 */
    public List<ModelEntity> findAllEnabled(ModelScope scope, String source) {
        LambdaQueryWrapper<ModelEntity> wrapper = new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getIsEnabled, 1);
        if (source != null && !source.isBlank()) {
            wrapper.eq(ModelEntity::getSource, source);
        }
        applyVisibility(wrapper, scope);
        List<ModelEntity> all = modelMapper.selectList(wrapper);
        all.sort(Comparator.comparingInt((ModelEntity m) -> scope.admin() || scope.teamId() == null
                        ? (isGlobal(m) ? globalSourceRank(m) : 10) : priority(m, scope))
                .thenComparing(m -> m.getSortOrder() == null ? Integer.MAX_VALUE : m.getSortOrder())
                .thenComparing(ModelEntity::getId));
        return all;
    }

    /** 按类型查询可见且启用的模型（当前作用域）。 */
    public List<ModelEntity> findByType(String modelType, ModelScope scope) {
        return findByType(modelType, scope, null);
    }

    /** 按类型查询可见且启用的模型，可按 source 收窄。 */
    public List<ModelEntity> findByType(String modelType, ModelScope scope, String source) {
        if (modelType == null || modelType.isBlank()) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<ModelEntity> wrapper = new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getIsEnabled, 1)
                .eq(ModelEntity::getModelType, modelType);
        if (source != null && !source.isBlank()) {
            wrapper.eq(ModelEntity::getSource, source);
        }
        applyVisibility(wrapper, scope);
        List<ModelEntity> all = modelMapper.selectList(wrapper);
        all.sort(Comparator.comparingInt((ModelEntity m) -> scope.admin() || scope.teamId() == null
                        ? (isGlobal(m) ? globalSourceRank(m) : 10) : priority(m, scope))
                .thenComparing(m -> m.getSortOrder() == null ? Integer.MAX_VALUE : m.getSortOrder())
                .thenComparing(ModelEntity::getId));
        return all;
    }

    /**
     * 按 modelCode 查可见模型（当前作用域）。同名多条时按 私有>团队>全局 取最优。
     */
    public ModelEntity findByCode(String modelCode, ModelScope scope) {
        if (modelCode == null || modelCode.isBlank()) {
            return null;
        }
        LambdaQueryWrapper<ModelEntity> wrapper = new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getModelCode, modelCode);
        applyVisibility(wrapper, scope);
        return pickBest(modelMapper.selectList(wrapper), scope);
    }

    /** 按类型查可见默认模型（当前作用域）。 */
    public ModelEntity findDefaultByType(String modelType, ModelScope scope) {
        if (modelType == null || modelType.isBlank()) {
            return null;
        }
        LambdaQueryWrapper<ModelEntity> wrapper = new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getIsEnabled, 1)
                .eq(ModelEntity::getModelType, modelType)
                .eq(ModelEntity::getIsDefault, 1);
        applyVisibility(wrapper, scope);
        return pickBest(modelMapper.selectList(wrapper), scope);
    }

    /** 在指定作用域内按 ID 查（用于管理面更新/删除前校验归属）。 */
    public ModelEntity findByIdInScope(Long id, ModelScope scope) {
        if (id == null) {
            return null;
        }
        LambdaQueryWrapper<ModelEntity> wrapper = new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getId, id);
        applyVisibility(wrapper, scope);
        return modelMapper.selectOne(wrapper);
    }

    // ══════════════════ 兼容重载：自动取当前作用域 ══════════════════
    // 保留旧签名，委托到带 scope 版本。运行时所有既有调用点零改动即获得归属隔离。

    public List<ModelEntity> findAllEnabled() {
        return findAllEnabled(currentScope(), null);
    }

    /** 按来源查询启用模型（兼容重载）。 */
    public List<ModelEntity> findAllEnabled(String source) {
        return findAllEnabled(currentScope(), source);
    }

    public List<ModelEntity> findByType(String modelType) {
        return findByType(modelType, currentScope(), null);
    }

    /** 按类型与来源查询启用模型（兼容重载）。 */
    public List<ModelEntity> findByType(String modelType, String source) {
        return findByType(modelType, currentScope(), source);
    }

    /** 按 modelCode 查可见模型（当前作用域）。历史调用点自动隔离。 */
    public ModelEntity findByCode(String modelCode) {
        return findByCode(modelCode, currentScope());
    }

    public ModelEntity findDefaultByType(String modelType) {
        return findDefaultByType(modelType, currentScope());
    }

    public void setDefault(Long id) {
        setDefault(id, currentScope());
    }

    // ══════════════════ 写操作 ══════════════════

    /** 新增模型，返回持久化后的 Entity（含自增 ID）。 */
    public ModelEntity insert(ModelEntity entity) {
        modelMapper.insert(entity);
        return entity;
    }

    /** 按 ID 覆盖更新模型字段。 */
    public void updateById(ModelEntity entity) {
        modelMapper.updateById(entity);
    }

    /** 逻辑禁用模型（is_enabled=0）。 */
    public void disable(Long id) {
        modelMapper.update(null,
            new LambdaUpdateWrapper<ModelEntity>()
                .eq(ModelEntity::getId, id)
                .set(ModelEntity::getIsEnabled, 0));
    }

    /**
     * 设为默认模型 — 同作用域同类型互斥。
     */
    public void setDefault(Long id, ModelScope scope) {
        ModelEntity entity = modelMapper.selectById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "模型不存在: " + id);
        }
        Long teamId = entity.getTeamId() == null ? 0L : entity.getTeamId();
        Long userId = entity.getUserId() == null ? 0L : entity.getUserId();
        // 同作用域同类型互斥：只清该 (team_id,user_id,model_type) 下的默认标记
        modelMapper.update(null,
            new LambdaUpdateWrapper<ModelEntity>()
                .eq(ModelEntity::getTeamId, teamId)
                .eq(ModelEntity::getUserId, userId)
                .eq(ModelEntity::getModelType, entity.getModelType())
                .set(ModelEntity::getIsDefault, 0));
        modelMapper.update(null,
            new LambdaUpdateWrapper<ModelEntity>()
                .eq(ModelEntity::getId, id)
                .set(ModelEntity::getIsDefault, 1));
    }

    /** 取消默认标记。 */
    public void cancelDefault(Long id) {
        modelMapper.update(null,
            new LambdaUpdateWrapper<ModelEntity>()
                .eq(ModelEntity::getId, id)
                .set(ModelEntity::getIsDefault, 0));
    }

    /** 在指定作用域内按 modelCode 判断是否已存在（唯一性校验用）。 */
    public ModelEntity findByCodeInScope(String modelCode, ModelScope scope) {
        if (modelCode == null || modelCode.isBlank()) {
            return null;
        }
        Long teamId = scope.teamId() == null ? 0L : scope.teamId();
        Long userId = scope.userId() == null ? 0L : scope.userId();
        return modelMapper.selectOne(
            new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getModelCode, modelCode)
                .eq(ModelEntity::getTeamId, teamId)
                .eq(ModelEntity::getUserId, userId));
    }

    /**
     * 在指定作用域 + 来源内按 modelCode 判断是否已存在。
     *
     * <p>trial（平台试用池）与 team（团队自带模型）各自独立命名空间：
     * 唯一键 uk_kb_model_scope_code 含 source 后，同名 code 可分别存在于不同 source。
     * 供平台创建试用模型查重用，避免被 team 池的同名历史模型误判为重复。</p>
     */
    public ModelEntity findByCodeInScopeAndSource(String modelCode, Long teamId, Long userId, String source) {
        if (modelCode == null || modelCode.isBlank()) {
            return null;
        }
        return modelMapper.selectOne(
            new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getModelCode, modelCode)
                .eq(ModelEntity::getTeamId, teamId == null ? 0L : teamId)
                .eq(ModelEntity::getUserId, userId == null ? 0L : userId)
                .eq(ModelEntity::getSource, source));
    }

    /** 按 ID 查询模型（内部运行时用，不受作用域限制）。 */
    public ModelEntity findById(Long id) {
        return modelMapper.selectById(id);
    }

    /** 按来源查询全部模型（平台试用池管理用，不受作用域限制）。 */
    public List<ModelEntity> findAllBySource(String source) {
        if (source == null || source.isBlank()) {
            return Collections.emptyList();
        }
        return modelMapper.selectList(new LambdaQueryWrapper<ModelEntity>()
                .eq(ModelEntity::getSource, source)
                .orderByAsc(ModelEntity::getSortOrder)
                .orderByAsc(ModelEntity::getId));
    }
}
