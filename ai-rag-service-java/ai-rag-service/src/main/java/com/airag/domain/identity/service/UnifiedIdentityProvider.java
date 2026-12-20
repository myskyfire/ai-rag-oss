package com.airag.domain.identity.service;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.framework.auth.model.SimpleLoginUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import java.util.Collections;

/**
 * 统一身份提供器 - 负责从各种来源解析和管理身份信息。
 *
 * 支持三种身份来源：
 * 1. 内部登录用户（从Session）
 * 2. 第三方系统Token调用（从Authorization header）
 * 3. MCP客户端调用（从网关注入）
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Service
public class UnifiedIdentityProvider implements CurrentIdentityProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnifiedIdentityProvider.class);
    private static final String UNIFIED_IDENTITY_KEY = "UNIFIED_IDENTITY";

    /**
     * ThreadLocal 存储跨系统身份，避免依赖 Sa-Token session（跨系统调用方可能没有登录会话）。
     */
    private static final ThreadLocal<UnifiedIdentity> CROSS_SYSTEM_IDENTITY_HOLDER = new ThreadLocal<>();

    /**
     * 从当前RequestContext中获取身份信息。
     * 优先级：
     * 1. ThreadLocal 中的跨系统身份（由 CrossSystemAuthInterceptor 注入）
     * 2. 如果已注入过，直接返回缓存的UnifiedIdentity
     * 3. 从Session中获取内部用户身份
     * 4. 如果都不存在，返回null（表示未认证）
     */
    public UnifiedIdentity getCurrentIdentity() {
        try {
            // 1. 优先检查 ThreadLocal 中的跨系统身份
            UnifiedIdentity crossIdentity = CROSS_SYSTEM_IDENTITY_HOLDER.get();
            if (crossIdentity != null) {
                return crossIdentity;
            }

            // 2. 检查是否已注入（来自RequestContext / Sa-Token session）
            Object cached = StpUtil.getSession().get(UNIFIED_IDENTITY_KEY);
            if (cached instanceof UnifiedIdentity) {
                return (UnifiedIdentity) cached;
            }

            // 3. 检查是否为内部登录用户
            Object userObj = StpUtil.getSession().get("user");
            if (userObj instanceof SimpleLoginUser) {
                SimpleLoginUser loginUser = (SimpleLoginUser) userObj;
                UnifiedIdentity identity = fromLoginUser(loginUser);
                // 缓存到session
                StpUtil.getSession().set(UNIFIED_IDENTITY_KEY, identity);
                return identity;
            }

            // 4. 都不存在
            return null;
        } catch (Exception e) {
            // 跨系统调用方没有 Sa-Token session，getSession() 可能抛异常
            // 此时如果 ThreadLocal 有值，上面已经返回了；没有则返回 null
            LOGGER.debug("获取当前身份异常（可能是无会话的跨系统调用）", e);
            return CROSS_SYSTEM_IDENTITY_HOLDER.get();
        }
    }

    /**
     * 从内部登录用户转换为UnifiedIdentity。
     */
    private UnifiedIdentity fromLoginUser(SimpleLoginUser loginUser) {
        UnifiedIdentity identity = new UnifiedIdentity();

        // 设置内部身份
        identity.setInternalUserId(Long.parseLong(loginUser.getUserId()));
        identity.setInternalTeamId(loginUser.getTeamId());
        identity.setInternalUserRole(loginUser.getRole());

        // 设置身份来源
        identity.setIdentitySource("login");
        identity.setTokenType("session");
        identity.setCrossSystem(false);

        // 设置权限范围（内部用户通常有所有权限）
        identity.setScopes(Collections.unmodifiableList(
            java.util.Arrays.asList("search", "read", "write", "manage")
        ));

        LOGGER.debug("从登录用户创建身份：{}", identity);
        return identity;
    }

    /**
     * 向RequestContext中注入跨系统身份信息（通过 ThreadLocal，不依赖 Sa-Token session）。
     * 通常由 CrossSystemAuthInterceptor 调用。
     */
    public void setCrossSystemIdentity(UnifiedIdentity identity) {
        if (identity == null) {
            CROSS_SYSTEM_IDENTITY_HOLDER.remove();
            return;
        }
        CROSS_SYSTEM_IDENTITY_HOLDER.set(identity);
        LOGGER.info("注入跨系统身份到 ThreadLocal：{}", identity);
    }

    /**
     * 清空跨系统身份（请求结束时调用）。
     */
    public void clearCrossSystemIdentity() {
        CROSS_SYSTEM_IDENTITY_HOLDER.remove();
    }

    /**
     * 向RequestContext中注入身份信息（用于内部登录用户）。
     * 注意：此方法依赖 Sa-Token session，不适用于跨系统调用方。
     * 跨系统调用请使用 {@link #setCrossSystemIdentity(UnifiedIdentity)}。
     */
    public void setCurrentIdentity(UnifiedIdentity identity) {
        if (identity == null) {
            StpUtil.getSession().delete(UNIFIED_IDENTITY_KEY);
            return;
        }

        StpUtil.getSession().set(UNIFIED_IDENTITY_KEY, identity);

        LOGGER.info("注入身份信息到当前上下文：{}", identity);
    }

    /**
     * 清空当前身份信息。
     */
    public void clearCurrentIdentity() {
        StpUtil.getSession().delete(UNIFIED_IDENTITY_KEY);
    }

    /**
     * 检查当前是否已认证（即存在身份信息）。
     */
    public boolean isAuthenticated() {
        return getCurrentIdentity() != null;
    }

    /**
     * 获取当前用户ID（支持内部和跨系统）。
     * @return 内部用户ID，如果未认证则返回null
     */
    public Long getCurrentUserId() {
        UnifiedIdentity identity = getCurrentIdentity();
        return identity != null ? identity.getInternalUserId() : null;
    }

    /**
     * 获取当前用户团队ID（支持内部和跨系统）。
     * @return 内部团队ID，如果未认证则返回null
     */
    public Long getCurrentTeamId() {
        // 内部登录用户：teamId 以 session 里的 user 为实时准绳。
        // switchTeam 改写的是 session.user.teamId，而 UNIFIED_IDENTITY 会缓存旧值，
        // 若读缓存会导致"切换工作空间后仍按旧团队建库"。跨系统调用无 session，回退到 identity。
        try {
            Object userObj = StpUtil.getSession().get("user");
            if (userObj instanceof SimpleLoginUser) {
                return ((SimpleLoginUser) userObj).getTeamId();
            }
        } catch (Exception ignored) {
            // 无 Sa-Token 会话的跨系统调用，走下方 identity 兜底
        }
        UnifiedIdentity identity = getCurrentIdentity();
        return identity != null ? identity.getInternalTeamId() : null;
    }

    @Override
    public boolean isAdmin() {
        UnifiedIdentity identity = getCurrentIdentity();
        return identity != null && identity.isAdmin();
    }

    /**
     * 检查当前用户是否为管理员。
     */
    public boolean isCurrentUserAdmin() {
        return isAdmin();
    }

    /**
     * 检查当前是否为跨系统调用。
     */
    public boolean isCurrentlyCrossSystem() {
        UnifiedIdentity identity = getCurrentIdentity();
        return identity != null && identity.isCrossSystem();
    }
}
