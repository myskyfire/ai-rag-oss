package com.airag.common.auth;

/**
 * 当前身份提供者接口，供框架层（如 PermissionHelper）获取当前调用方身份。
 *
 * <p>实现类通过 Spring 注入到 {@code PermissionHelper}，使其同时支持
 * 内部登录用户（Session）和跨系统调用用户（Bearer Token）。
 *
 * @author Copilot
 * @since 2026-07-03
 */
public interface CurrentIdentityProvider {

    /**
     * 获取当前用户内部 ID。
     *
     * @return 内部用户 ID，未认证时返回 null
     */
    Long getCurrentUserId();

    /**
     * 获取当前用户团队 ID。
     *
     * @return 内部团队 ID，admin 或未认证时返回 null
     */
    Long getCurrentTeamId();

    /**
     * 当前用户是否为管理员（admin）。
     *
     * @return true 表示管理员
     */
    boolean isAdmin();
}
