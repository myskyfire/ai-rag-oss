package com.airag.framework.auth.service;

import com.airag.framework.auth.config.AuthProperties;
import com.airag.framework.auth.model.SimpleLoginUser;
import org.springframework.stereotype.Component;

/**
 * 基于本地配置文件的用户信息解析器（权宜之计）。
 *
 * <p>从 {@link AuthProperties} 中根据 userId 查找用户的 teamId 和 role。
 * 后续接入统一登录账户体系后，替换为数据库/SSO 实现，
 * 只需实现 {@link UserInfoResolver} 接口并标注 {@code @Component}（或用 {@code @Primary} 覆盖）即可。
 *
 * @author Copilot
 * @since 2026-07-03
 */
@Component
public class ConfigUserInfoResolver implements UserInfoResolver {

    private final AuthProperties authProperties;

    public ConfigUserInfoResolver(AuthProperties authProperties) {
        this.authProperties = authProperties;
    }

    @Override
    public UserInfo resolve(Long internalUserId) {
        if (internalUserId == null) {
            return null;
        }
        String userIdStr = String.valueOf(internalUserId);
        return authProperties.allUsers().stream()
                .filter(u -> u.getUserId() != null && u.getUserId().equals(userIdStr))
                .findFirst()
                .map(u -> new UserInfo(u.getTeamId(), u.getRole(), u.getTeamRole()))
                .orElse(null);
    }
}
