package com.airag.application.auth;

import com.airag.framework.auth.config.AuthProperties;
import com.airag.framework.auth.model.SimpleLoginUser;
import com.airag.framework.auth.service.UserInfoResolver;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 数据库版用户信息解析器（@Primary 覆盖配置版）。
 *
 * <p>供跨系统调用按 internalUserId 解析 teamId / role：
 * 先查 sys_user（注册用户），找不到再回退到配置 admin（user_id=0）。
 * 本地登录不走此解析器（走 sa-token session 中的 SimpleLoginUser）。</p>
 */
@Component
@Primary
public class DbUserInfoResolver implements UserInfoResolver {

    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final AuthProperties authProperties;

    public DbUserInfoResolver(UserRepository userRepository, TeamRepository teamRepository,
                              AuthProperties authProperties) {
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
        this.authProperties = authProperties;
    }

    @Override
    public UserInfo resolve(Long internalUserId) {
        if (internalUserId == null) {
            return null;
        }

        // 1. 数据库注册用户
        UserEntity user = userRepository.findById(internalUserId);
        if (user != null && "active".equals(user.getStatus())) {
            return new UserInfo(user.getTeamId(), "user",
                    teamRepository.resolveTeamRole(user.getTeamId(), internalUserId));
        }

        // 2. 回退配置账号（admin 及 dev 测试账号）
        String userIdStr = String.valueOf(internalUserId);
        for (SimpleLoginUser u : authProperties.allUsers()) {
            if (u.getUserId() != null && u.getUserId().equals(userIdStr)) {
                return new UserInfo(u.getTeamId(), u.getRole(), u.getTeamRole());
            }
        }
        return null;
    }
}
