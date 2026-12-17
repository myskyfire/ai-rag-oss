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
 * <p>初始判态（上传入口调用，V2 叠加预审扫描裁决）：
 * <ul>
 *   <li>扫描 DUPLICATE → {@link ScanVerdict#BLOCKED_CODE}，硬卡拒绝上传（管理员同样不豁免）；</li>
 *   <li>平台超管/OWNER/ADMIN → published + 豁免留痕；SUSPICIOUS 时需本人确认、责任自负；</li>
 *   <li>团队未开启审批 + 普通成员 + CLEAN → published（自动放行）；</li>
 *   <li>团队未开启审批 + 普通成员 + SUSPICIOUS → in_review（强制审批）；</li>
 *   <li>团队开启审批 + 普通成员 → in_review；角色判不出来 → fail-closed 进 in_review，不信任前端。</li>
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
     * 计算新上传条目的初始审批态（不带扫描裁决，等价扫描 CLEAN）。
     * 保留此重载供 FAQ 等尚未接入预审扫描的调用方使用，行为与 V1 一致。
     */
    public InitialStatus resolveInitialStatus(Long teamId) {
        return resolveInitialStatus(teamId, ScanVerdict.CLEAN);
    }

    /**
     * 计算新上传条目的初始审批态（V2：叠加预审扫描裁决）。
     *
     * <p>审批开关是根开关，扫描裁决只是在「免审模式」下提供兜底；二者正交：</p>
     * <ul>
     *   <li>团队关闭审批 + 扫描 CLEAN → published 自动放行；</li>
     *   <li>团队关闭审批 + 扫描 SUSPICIOUS → 强制 in_review（无视免审）；</li>
     *   <li>团队开启审批 → 一律 in_review；管理员/平台超管的豁免属既有特权，保持 published+bypassed；</li>
     *   <li>角色判不出来 → fail-closed 进 in_review。</li>
     * </ul>
     * <p>注意：DUPLICATE（100% 重复）应由上传入口在上游硬卡，不应走到这里；万一传入，
     * 也按 fail-closed 进 in_review，绝不自动发布。</p>
     *
     * @param teamId  知识库所属团队
     * @param verdict 预审扫描裁决；null 按 SUSPICIOUS 处理（fail-closed）
     */
    public InitialStatus resolveInitialStatus(Long teamId, ScanVerdict verdict) {
        ScanVerdict effective = verdict == null ? ScanVerdict.SUSPICIOUS : verdict;

        // 身份判定（管理员维度）：平台超管 或 团队 ADMIN+。
        Long userId = currentUserId();
        boolean platformAdmin = authorizationService.isPlatformAdmin();
        MemberRole role = teamId == null ? null : authorizationService.getRole(teamId, userId);
        boolean adminUploader = platformAdmin || (role != null && role.isAdminPlus());

        // 规则 1：100% 重复 / 严重损坏 —— 硬卡对所有人（含管理员）一致生效。
        // 正常应由上传入口在上游拦截；此处兜底返回特殊码 BLOCKED，由调用方拒绝入库并提示。
        if (effective.isBlocked()) {
            LOGGER.info("【审批判态】扫描判定硬卡（重复/损坏），拒绝上传 | teamId={} | adminUploader={}",
                teamId, adminUploader);
            return new InitialStatus(ScanVerdict.BLOCKED_CODE, false, role);
        }

        boolean reviewRequired = isReviewRequired(teamId);

        // 规则 2：管理员上传。
        // 方案乙（上传后确认）：命中扫描问题（SUSPICIOUS）时，管理员与普通成员一样先落
        // in_review 待确认，绝不立即 published——否则确认卡还没弹就已经烧了 embedding token，
        // 与「审批/确认前不入库」的核心不变量冲突。管理员的豁免权在「确认卡点继续」时兑现：
        // 本人确认、责任自负，由 confirmScan 直接触发入库（见 LifecycleReviewUseCase）。
        // 扫描 CLEAN 时管理员才走既有豁免、直接 published。
        if (adminUploader) {
            MemberRole effectiveRole = platformAdmin ? MemberRole.OWNER : role;
            if (effective.needsReview()) {
                LOGGER.info("【审批判态】管理员上传命中扫描问题，先落待确认态 | teamId={} | role={}",
                    teamId, effectiveRole.getCode());
                return new InitialStatus(ReviewStatus.IN_REVIEW.getCode(), false, effectiveRole);
            }
            return new InitialStatus(ReviewStatus.PUBLISHED.getCode(), true, effectiveRole);
        }

        // 规则 3：普通成员上传。
        if (reviewRequired) {
            // 开关 ON：严格把关，一律进待审。
            return new InitialStatus(ReviewStatus.IN_REVIEW.getCode(), false, role);
        }
        // 开关 OFF：自动审批模式，扫描命中问题则强制转人工（无视免审）。
        if (effective.needsReview()) {
            LOGGER.info("【审批判态】免审团队命中扫描问题，强制转人工 | teamId={} | verdict={}", teamId, effective);
            return new InitialStatus(ReviewStatus.IN_REVIEW.getCode(), false, role);
        }
        return new InitialStatus(ReviewStatus.PUBLISHED.getCode(), false, role);
    }

    private Long currentUserId() {
        return identityProvider.getCurrentUserId();
    }
}
