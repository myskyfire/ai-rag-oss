package com.airag.framework.auth.service;

/**
 * 用户信息解析器：根据内部用户 ID 解析用户的团队 ID 和角色。
 *
 * <p>当前实现从本地配置文件读取（{@link ConfigUserInfoResolver}），
 * 后续接入统一登录账户体系后，替换为数据库或 SSO 实现即可，
 * 无需改动 {@code CrossSystemAuthInterceptor}。
 *
 * @author Copilot
 * @since 2026-07-03
 */
public interface UserInfoResolver {

    /**
     * 根据内部用户 ID 解析用户信息。
     *
     * @param internalUserId 内部用户 ID
     * @return 用户信息，找不到返回 null
     */
    UserInfo resolve(Long internalUserId);

    /**
     * 用户信息载体。
     */
    final class UserInfo {
        private final Long teamId;
        private final String role;
        private final String teamRole;

        public UserInfo(Long teamId, String role) {
            this(teamId, role, null);
        }

        public UserInfo(Long teamId, String role, String teamRole) {
            this.teamId = teamId;
            this.role = role;
            this.teamRole = teamRole;
        }

        public Long getTeamId() {
            return teamId;
        }

        public String getRole() {
            return role;
        }

        /** 团队角色 owner/admin/member/readonly */
        public String getTeamRole() {
            return teamRole;
        }
    }
}
