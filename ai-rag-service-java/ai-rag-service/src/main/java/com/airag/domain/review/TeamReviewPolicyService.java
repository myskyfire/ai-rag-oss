package com.airag.domain.review;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.enums.MemberRole;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.repository.TeamRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 团队级审批策略（V1.4）：审批是否开启由团队管理员决定，默认开启。
 *
 * <p>与全局 {@code rag.review.enabled} 的关系：全局开关是"机制总闸"（灰度/回滚用），
 * 团队策略是"业务开关"。只有两者都开时审批才生效；本服务只管团队策略层。</p>
 *
 * <p>初始判态（上传入口调用）：
 * <ul>
 *   <li>团队未开启审批 → published（无需审）；</li>
 *   <li>团队开启审批 + 平台超管/OWNER/ADMIN → published + 豁免留痕；</li>
 *   <li>团队开启审批 + MEMBER/READONLY → in_review；</li>
 *   <li>角色判不出来（非成员/脏数据）→ fail-closed 进 in_review，不信任前端。</li>
 * </ul>
 */
@Service
public class TeamReviewPolicyService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TeamReviewPolicyService.class);

    /** settings JSON 中的审批开关 key。 */
    public static final String KEY_REVIEW_REQUIRED = "reviewRequired";

    private final TeamRepository teamRepository;
    private final TeamAuthorizationService authorizationService;
    private final CurrentIdentityProvider identityProvider;

    public TeamReviewPolicyService(TeamRepository teamRepository,
                                   TeamAuthorizationService authorizationService,
                                   CurrentIdentityProvider identityProvider) {
        this.teamRepository = teamRepository;
        this.authorizationService = authorizationService;
        this.identityProvider = identityProvider;
    }

    /** 团队是否要求审批：缺省/null/脏数据一律视为 true（默认开）。 */
    public boolean isReviewRequired(Long teamId) {
        if (teamId == null) {
            // 无团队归属（历史孤儿数据）→ 保守起见按开启处理
            return true;
        }
        TeamEntity team = teamRepository.findById(teamId);
        if (team == null || team.getSettings() == null || team.getSettings().isBlank()) {
            return true;
        }
        try {
            JSONObject settings = JSONUtil.parseObj(team.getSettings());
            Boolean value = settings.getBool(KEY_REVIEW_REQUIRED, Boolean.TRUE);
            return value == null ? true : value;
        } catch (Exception e) {
            LOGGER.warn("【团队审批策略】settings 解析失败，按开启处理 | teamId={} | reason={}",
                    teamId, e.getMessage());
            return true;
        }
    }

    /** 设置团队审批开关（只改 reviewRequired 一个 key，保留其它策略）。 */
    public void setReviewRequired(Long teamId, boolean required) {
        TeamEntity team = authorizationService.requireTeam(teamId);
        JSONObject settings = team.getSettings() == null || team.getSettings().isBlank()
                ? JSONUtil.createObj() : JSONUtil.parseObj(team.getSettings());
        settings.set(KEY_REVIEW_REQUIRED, required);
        teamRepository.updateSettings(teamId, settings.toString());
        LOGGER.info("【团队审批策略】已更新 | teamId={} | reviewRequired={}", teamId, required);
    }

    /** 判态结果：初始状态 + 是否为管理员豁免（豁免需写审计）。 */
    public record InitialStatus(String reviewStatus, boolean bypassed, MemberRole role) {}

    /**
     * 计算新上传条目的初始审批态。身份取登录上下文，不信任前端传参。
     *
     * @param teamId 知识库所属团队
     */
    public InitialStatus resolveInitialStatus(Long teamId) {
        if (!isReviewRequired(teamId)) {
            return new InitialStatus(ReviewStatus.PUBLISHED.getCode(), false, null);
        }
        Long userId = currentUserId();
        if (authorizationService.isPlatformAdmin()) {
            return new InitialStatus(ReviewStatus.PUBLISHED.getCode(), true, MemberRole.OWNER);
        }
        MemberRole role = teamId == null ? null : authorizationService.getRole(teamId, userId);
        if (role != null && role.isAdminPlus()) {
            return new InitialStatus(ReviewStatus.PUBLISHED.getCode(), true, role);
        }
        // fail-closed：角色判不出来（非成员/脏数据）也要进待审，绝不直接发布
        return new InitialStatus(ReviewStatus.IN_REVIEW.getCode(), false, role);
    }

    private Long currentUserId() {
        return identityProvider.getCurrentUserId();
    }
}
