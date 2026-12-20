package com.airag.framework.auth.service;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.framework.auth.model.SimpleLoginUser;
import java.util.Collections;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 简易权限工具类：admin 全量访问，user 仅能访问自己 teamId 的数据。
 *
 * <p>同时支持内部登录用户（Sa-Token Session）和跨系统调用用户（Bearer Token）。
 * 优先通过 {@link CurrentIdentityProvider} 获取身份，回退到 Sa-Token Session。
 *
 * @author Copilot
 * @since 2026-07-01
 */
public final class PermissionHelper {

    /** 由 Spring 注入的跨系统身份提供者，可能为 null（启动初期） */
    private static volatile CurrentIdentityProvider identityProvider;

    private PermissionHelper() {}

    /**
     * Spring 注入器，将 {@link CurrentIdentityProvider} 注入到静态字段。
     */
    @Component
    public static class Injector {
        @Autowired
        public Injector(CurrentIdentityProvider provider) {
            PermissionHelper.identityProvider = provider;
        }
    }

    public static final String ROLE_ADMIN = "admin";

    /**
     * 获取当前登录用户信息。
     *
     * <p>优先通过 {@link CurrentIdentityProvider} 获取（支持跨系统调用），
     * 回退到 Sa-Token Session（内部登录用户）。
     *
     * @return 当前用户信息，未认证时返回 null
     */
    private static SimpleLoginUser getCurrentUser() {
        // 1. 优先通过 CurrentIdentityProvider 获取（支持跨系统调用）
        if (identityProvider != null) {
            Long userId = identityProvider.getCurrentUserId();
            if (userId != null) {
                SimpleLoginUser user = new SimpleLoginUser();
                user.setUserId(String.valueOf(userId));
                user.setTeamId(identityProvider.getCurrentTeamId());
                user.setRole(identityProvider.isAdmin() ? ROLE_ADMIN : "user");
                // CurrentIdentityProvider 无 teamRole 概念；内部登录时从 Sa-Token session
                // 补齐完整身份（尤其 teamRole），否则 isTeamAdmin() 恒为 false。
                // 跨系统调用无 session，保持 null（由 isAdmin/platformAdmin 兜底）。
                try {
                    Object raw = StpUtil.getSession().get("user");
                    if (raw instanceof SimpleLoginUser sessionUser
                            && String.valueOf(userId).equals(sessionUser.getUserId())) {
                        user.setTeamRole(sessionUser.getTeamRole());
                        if (sessionUser.isPlatformAdmin()) {
                            user.setPlatformAdmin(true);
                        }
                    }
                } catch (Exception ignored) {
                    // 无 Sa-Token 会话的跨系统调用，跳过
                }
                return user;
            }
        }

        // 2. 回退到 Sa-Token Session（内部登录用户）
        try {
            return (SimpleLoginUser) StpUtil.getSession().get("user");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取当前登录用户可访问的 teamId 列表。admin 返回 null 表示不限制。
     */
    public static List<Long> getAccessibleTeamIds() {
        SimpleLoginUser user = getCurrentUser();
        if (user == null) return Collections.emptyList();
        if (ROLE_ADMIN.equals(user.getRole())) return null;
        if (user.getTeamId() == null) return Collections.emptyList();
        return Collections.singletonList(user.getTeamId());
    }

    /** 当前用户是否为 admin（登录身份 role，存量兼容） */
    public static boolean isAdmin() {
        SimpleLoginUser user = getCurrentUser();
        String role = user != null ? user.getRole() : null;
        return ROLE_ADMIN.equals(role);
    }

    /**
     * 当前用户是否为平台超级管理员（独立链路，来自 sys_user.is_platform_admin）。
     * 与团队 RBAC / 团队开关正交，不受 enable_rbac 之类开关连坐；所有超管操作强制审计。
     * 登录会话写入该标记；存量 admin 身份作为兼容回退。
     */
    public static boolean isPlatformAdmin() {
        SimpleLoginUser user = getCurrentUser();
        if (user == null) {
            return false;
        }
        return user.isPlatformAdmin() || ROLE_ADMIN.equals(user.getRole());
    }

    /** 当前用户的团队角色：owner/admin/member/readonly，未解析到返回 null。 */
    public static String getCurrentTeamRole() {
        SimpleLoginUser user = getCurrentUser();
        return user == null ? null : user.getTeamRole();
    }

    /** 团队管理员（owner / admin）；平台管理员与旧 admin 身份一并视为具备。 */
    public static boolean isTeamAdmin() {
        String teamRole = getCurrentTeamRole();
        return isAdmin() || isPlatformAdmin()
                || "owner".equals(teamRole) || "admin".equals(teamRole);
    }

    /**
     * 验证是否允许访问该 teamId 的知识库。非 admin 且 teamId 不匹配时抛出 403。
     *
     * @param kbTeamId 知识库所属团队 ID
     * @throws BizException 越权时抛出
     */
    public static void requireAccess(Long kbTeamId) {
        if (isAdmin()) return;
        Long userTeamId = getCurrentUserTeamId();
        if (userTeamId == null || !userTeamId.equals(kbTeamId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权访问该知识库");
        }
    }

    /** 验证是否允许访问该 teamId 的知识库 */
    public static boolean canAccessTeam(Long kbTeamId) {
        List<Long> allowed = getAccessibleTeamIds();
        if (allowed == null) return true; // admin
        return kbTeamId != null && allowed.contains(kbTeamId);
    }

    /** 获取当前用户的 teamId（admin 返回 null 表示不限制） */
    public static Long getCurrentUserTeamId() {
        SimpleLoginUser user = getCurrentUser();
        if (user == null) return null;
        String role = user.getRole();
        if (ROLE_ADMIN.equals(role)) return null;
        return user.getTeamId();
    }

    /** 获取当前用户的 userId */
    public static Long getCurrentUserId() {
        SimpleLoginUser user = getCurrentUser();
        if (user == null) return null;
        String uid = user.getUserId();
        return uid != null ? Long.valueOf(uid) : null;
    }
}
