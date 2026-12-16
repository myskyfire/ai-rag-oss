package com.airag.domain.permission.service;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.enums.VisibilityScope;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.model.SimpleLoginUser;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.repository.KbAclRuleRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 权限检查服务。
 *
 * <p>负责验证用户对资源的访问权限，包括visibility_scope判定和ACL规则校验。</p>
 *
 * <p>设计依据：{@code RAG权限模型详细设计文档.md} §10 权限判定优先级</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Service
public class PermissionCheckService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PermissionCheckService.class);

    private final KbAclRuleRepository kbAclRuleRepository;
    private final UnifiedIdentityProvider unifiedIdentityProvider;

    public PermissionCheckService(KbAclRuleRepository kbAclRuleRepository,
                                  UnifiedIdentityProvider unifiedIdentityProvider) {
        this.kbAclRuleRepository = kbAclRuleRepository;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
    }

    /**
     * 检查用户是否有权访问指定资源。
     *
     * @param resourceType 资源类型（kb/item/faq）
     * @param resourceId   资源ID
     * @param visibilityScope 可见范围
     * @param resourceTeamId 资源所属团队ID
     * @param resourceOwnerId 资源所有者ID
     * @return 是否有权访问
     */
    public boolean canAccess(String resourceType, Long resourceId, String visibilityScope,
                             Long resourceTeamId, Long resourceOwnerId) {
        // 1. 超级管理员全量访问
        if (PermissionHelper.isAdmin()) {
            return true;
        }

        Long currentUserId = getCurrentUserId();
        Long currentTeamId = PermissionHelper.getCurrentUserTeamId();

        // 2. 检查显式拒绝 (deny) - 优先级最高
        if (hasDenyRule(resourceType, resourceId)) {
            return false;
        }

        // 3. 检查显式允许 (allow)
        if (hasAllowRule(resourceType, resourceId)) {
            return true;
        }

        // 4. 基于visibility_scope判定
        return canAccessByVisibilityScope(visibilityScope, resourceTeamId, resourceOwnerId,
                                          currentUserId, currentTeamId);
    }

    /**
     * 基于visibility_scope判定访问权限。
     */
    private boolean canAccessByVisibilityScope(String visibilityScope, Long resourceTeamId,
                                               Long resourceOwnerId, Long currentUserId,
                                               Long currentTeamId) {
        VisibilityScope scope = VisibilityScope.fromValue(visibilityScope);

        return switch (scope) {
            case PUBLIC -> true; // 所有已认证用户可访问

            case TEAM -> {
                // 用户需属于资源对应团队
                yield currentTeamId != null && currentTeamId.equals(resourceTeamId);
            }

            case PROJECT -> {
                // 一期通过team_id + owner_id组合处理
                yield currentTeamId != null && currentTeamId.equals(resourceTeamId);
            }

            case PRIVATE -> {
                // 仅owner或指定用户可见
                yield currentUserId != null && currentUserId.equals(resourceOwnerId);
            }

            case CUSTOM -> {
                // 需结合ACL判定，此处应返回false让ACL逻辑接手
                yield false;
            }
        };
    }

    /**
     * 检查是否存在显式拒绝规则。
     */
    private boolean hasDenyRule(String resourceType, Long resourceId) {
        Long currentUserId = getCurrentUserId();
        Long currentTeamId = PermissionHelper.getCurrentUserTeamId();

        List<KbAclRuleEntity> rules = kbAclRuleRepository.selectByResource(resourceType, resourceId);

        for (KbAclRuleEntity rule : rules) {
            if (!"deny".equals(rule.getEffectType())) {
                continue;
            }

            // 检查规则是否适用于当前用户
            if (isRuleApplicable(rule, currentUserId, currentTeamId)) {
                return true; // 存在拒绝规则
            }
        }

        return false;
    }

    /**
     * 检查是否存在显式允许规则。
     */
    private boolean hasAllowRule(String resourceType, Long resourceId) {
        Long currentUserId = getCurrentUserId();
        Long currentTeamId = PermissionHelper.getCurrentUserTeamId();

        List<KbAclRuleEntity> rules = kbAclRuleRepository.selectByResource(resourceType, resourceId);

        for (KbAclRuleEntity rule : rules) {
            if (!"allow".equals(rule.getEffectType())) {
                continue;
            }

            // 检查规则是否适用于当前用户
            if (isRuleApplicable(rule, currentUserId, currentTeamId)) {
                return true; // 存在允许规则
            }
        }

        return false;
    }

    /**
     * 判断ACL规则是否适用于当前用户。
     */
    private boolean isRuleApplicable(KbAclRuleEntity rule, Long currentUserId, Long currentTeamId) {
        String subjectType = rule.getSubjectType();
        if (subjectType == null || rule.getSubjectId() == null) {
            return false;
        }

        return switch (subjectType) {
            case "user" -> rule.getSubjectId().equals(currentUserId);
            case "team" -> rule.getSubjectId().equals(currentTeamId);
            case "role" -> {
                // TODO: 一期先不支持角色级ACL，后续补充
                yield false;
            }
            default -> false;
        };
    }

    /**
     * 批量计算被 ACL 显式拒绝的资源 ID。
     *
     * <p>供检索召回后的 item 级 ACL 过滤使用。与 {@link #canAccess} 不同，这里
     * <b>只判定显式规则、不做 visibility_scope 兜底</b>：KB 级授权已在上游收敛过，
     * item 关卡的职责仅是叠加"显式 deny 覆盖层"。若在 item 层重复 visibility_scope
     * 判定，会把"跨团队但已获 KB 授权"的用户误杀（当前 28 条 item 全是 team 可见，
     * 直接套用等于把成员可见性推翻）。</p>
     *
     * <p>deny 优先于 allow：只要存在一条适用于当前主体的 deny 规则，该资源即被拒绝。
     * 管理员不受限制，返回空集合。</p>
     *
     * @param resourceType 资源类型（item/faq）
     * @param resourceIds  待判定的资源 ID 集合
     * @return 被显式拒绝的资源 ID 集合
     */
    public Set<Long> resolveExplicitlyDenied(String resourceType, Collection<Long> resourceIds) {
        Set<Long> denied = new HashSet<>();
        if (resourceIds == null || resourceIds.isEmpty()) {
            return denied;
        }
        if (PermissionHelper.isAdmin()) {
            return denied;
        }

        Long currentUserId = getCurrentUserId();
        Long currentTeamId = PermissionHelper.getCurrentUserTeamId();

        List<KbAclRuleEntity> rules = kbAclRuleRepository.selectByResourceIds(resourceType, resourceIds);
        Map<Long, List<KbAclRuleEntity>> byResource = new HashMap<>();
        for (KbAclRuleEntity rule : rules) {
            byResource.computeIfAbsent(rule.getResourceId(), k -> new ArrayList<>()).add(rule);
        }

        for (Long resourceId : resourceIds) {
            List<KbAclRuleEntity> resourceRules = byResource.get(resourceId);
            if (resourceRules == null) {
                continue;
            }
            // deny 优先：命中任一适用 deny 即拒绝，不再看 allow
            for (KbAclRuleEntity rule : resourceRules) {
                if ("deny".equals(rule.getEffectType())
                        && isRuleApplicable(rule, currentUserId, currentTeamId)) {
                    denied.add(resourceId);
                    break;
                }
            }
        }
        return denied;
    }

    /**
     * 验证用户是否有权访问，无权则抛出异常。
     */
    public void requireAccess(String resourceType, Long resourceId, String visibilityScope,
                              Long resourceTeamId, Long resourceOwnerId) {
        if (!canAccess(resourceType, resourceId, visibilityScope, resourceTeamId, resourceOwnerId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权访问该资源");
        }
    }

    /**
     * 获取当前登录用户ID。
     * 优先级：
     * 1. 从UnifiedIdentityProvider获取（支持跨系统调用）
     * 2. 从Session中获取（内部用户）
     * 3. 都不存在返回null
     */
    private Long getCurrentUserId() {
        try {
            // 1. 优先从UnifiedIdentityProvider获取
            Long userId = unifiedIdentityProvider.getCurrentUserId();
            if (userId != null) {
                return userId;
            }

            // 2. 回退到直接从Session获取（内部用户）
            Object userObj = StpUtil.getSession().get("user");
            if (userObj instanceof SimpleLoginUser user) {
                return Long.valueOf(user.getUserId());
            }

            return null;
        } catch (Exception e) {
            LOGGER.debug("获取当前用户ID异常", e);
            return null;
        }
    }
}
