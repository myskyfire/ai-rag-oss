package com.airag.domain.identity.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A6：离职/调岗生命周期回收（状态机，不引入工作流引擎）。
 *
 * <p>离职（OFFBOARD）事件触发三类回收：停用 sys_user 账号、撤销该用户全部 API Key、
 * 退出其所有团队。OWNER 身份的团队跳过退出（避免团队无主），记录告警由管理员后续转让。
 * 调岗（TRANSFER）由 A2/A4 的组织同步做属性更新，本用例只处理离职全回收。</p>
 *
 * <p>幂等：重复 offboard 已停用账号不再重复撤销，返回已回收标记。</p>
 */
@Component
public class OffboardingUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(OffboardingUseCase.class);

    private final UserRepository userRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final TeamRepository teamRepository;

    public OffboardingUseCase(UserRepository userRepository, ApiKeyRepository apiKeyRepository,
                              TeamRepository teamRepository) {
        this.userRepository = userRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.teamRepository = teamRepository;
    }

    /** 回收结果。 */
    public record OffboardResult(Long userId, boolean accountDisabled,
                                 int apiKeysRevoked, int teamsLeft, List<Long> ownerTeamsSkipped) {
    }

    public OffboardResult offboard(Long userId) {
        UserEntity user = userRepository.findById(userId);
        if (user == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "用户不存在");
        }
        boolean alreadyDisabled = "inactive".equals(user.getStatus());

        // 1. 停用账号（幂等）
        if (!alreadyDisabled) {
            user.setStatus("inactive");
            userRepository.updateById(user);
        }

        // 2. 撤销全部 active API Key
        int keysRevoked = 0;
        for (ApiKeyEntity key : apiKeyRepository.findByUserId(userId)) {
            apiKeyRepository.revoke(key.getId());
            keysRevoked++;
        }

        // 3. 退出所有团队（OWNER 跳过，避免团队无主）
        int teamsLeft = 0;
        List<Long> skipped = new ArrayList<>();
        for (TeamEntity team : teamRepository.listByUser(userId)) {
            TeamMemberEntity membership = teamRepository.findMembership(team.getId(), userId);
            if (membership == null || !"active".equals(membership.getStatus())) {
                continue;
            }
            if ("owner".equals(membership.getMemberRole())) {
                skipped.add(team.getId());
                continue;
            }
            teamRepository.leave(team.getId(), userId);
            teamsLeft++;
        }

        LOGGER.info("【离职回收】完成 | userId={} | accountDisabled={} | keysRevoked={} | teamsLeft={} | ownerSkipped={}",
                userId, !alreadyDisabled, keysRevoked, teamsLeft, skipped);
        return new OffboardResult(userId, !alreadyDisabled, keysRevoked, teamsLeft, skipped);
    }
}
