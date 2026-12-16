package com.airag.domain.team.service;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.enums.MemberRole;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.springframework.stereotype.Service;

/**
 * 团队统一授权服务（RBAC 单一判定入口）。
 *
 * <p>把"当前用户在某团队是什么角色、能不能做某动作"收敛到一处，
 * 杜绝各 controller/service 散落 {@code role.equals("admin")} 字符串比较——
 * WeKnora 源码注释自承"选错 guard 是 RBAC bug 最常见来源"。</p>
 *
 * <p>三条不变量：
 * <ol>
 *   <li>平台超管与团队角色正交：{@link #isPlatformAdmin()} 不依赖任何团队开关；</li>
 *   <li>角色判定一律走 {@link MemberRole#atLeast(MemberRole)} 等级比较；</li>
 *   <li>非成员角色未知时 fail-closed——视为无权限。</li>
 * </ol>
 */
@Service
public class TeamAuthorizationService {

    private final TeamRepository teamRepository;
    private final CurrentIdentityProvider identityProvider;
    private final UserRepository userRepository;

    public TeamAuthorizationService(TeamRepository teamRepository,
                                    CurrentIdentityProvider identityProvider,
                                    UserRepository userRepository) {
        this.teamRepository = teamRepository;
        this.identityProvider = identityProvider;
        this.userRepository = userRepository;
    }

    /**
     * 当前用户是否为平台超级管理员（与团队 RBAC 正交，不受任何团队开关影响）。
     *
     * <p>独立链路：以数据库 sys_user.is_platform_admin 为准（显式授权，恒为超管）；
     * 存量兼容回退到登录身份 identityProvider.isAdmin()。团队级 enabled 开关不参与本判定，
     * 避免 WeKnora「enable_rbac=false 静默全关」式的连坐。超管操作全程审计由审计拦截器保证。</p>
     */
    public boolean isPlatformAdmin() {
        Long userId = identityProvider != null ? identityProvider.getCurrentUserId() : null;
        if (userRepository != null && userRepository.isPlatformAdmin(userId)) {
            return true;
        }
        return identityProvider != null && identityProvider.isAdmin();
    }

    /** 当前用户在指定团队的角色；非成员返回 null。 */
    public MemberRole getRole(Long teamId, Long userId) {
        if (teamId == null || userId == null) {
            return null;
        }
        TeamMemberEntity membership = teamRepository.findMembership(teamId, userId);
        if (membership == null || !"active".equals(membership.getStatus())) {
            return null;
        }
        return MemberRole.fromCodeOrNull(membership.getMemberRole());
    }

    /** 当前登录用户在指定团队的角色。 */
    public MemberRole getCurrentUserRole(Long teamId) {
        return getRole(teamId, identityProvider.getCurrentUserId());
    }

    /** 是否为团队 ADMIN 及以上（含 OWNER）。 */
    public boolean isAdminPlus(Long teamId, Long userId) {
        MemberRole role = getRole(teamId, userId);
        return isPlatformAdmin() || (role != null && role.isAdminPlus());
    }

    /** 是否为团队 OWNER。 */
    public boolean isOwner(Long teamId, Long userId) {
        MemberRole role = getRole(teamId, userId);
        return role == MemberRole.OWNER;
    }

    /** 要求 ADMIN+，否则抛 403。 */
    public void requireAdminPlus(Long teamId, Long userId) {
        if (!isAdminPlus(teamId, userId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅团队管理员及以上可执行该操作");
        }
    }

    /** 要求 OWNER 或平台超管，否则抛 403。 */
    public void requireOwner(Long teamId, Long userId) {
        if (isPlatformAdmin()) {
            return;
        }
        if (!isOwner(teamId, userId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅团队拥有者可执行该操作");
        }
    }

    /** 要求为在册成员，否则抛 403。 */
    public void requireMember(Long teamId, Long userId) {
        if (!isPlatformAdmin() && !teamRepository.isActiveMember(teamId, userId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "你不是该团队成员");
        }
    }

    /**
     * 防提权校验：操作者能否把目标成员设为 targetRole。
     *
     * <p>规则（对应设计文档 §7.7.3）：
     * <ol>
     *   <li>不能改自己的角色（防自我提权/降权）；</li>
     *   <li>目标角色必须严格低于操作者角色等级——"提权到同级"也不允许；</li>
     *   <li>OWNER 只能有一个，不能把 MEMBER/ADMIN 直接提为 OWNER（转让走独立接口）；</li>
     *   <li>平台超管不受团队角色等级限制，但也不能把人提为 OWNER。</li>
     * </ol>
     */
    public void requireCanChangeRole(Long teamId, Long operatorId, Long targetUserId,
                                     MemberRole targetRole) {
        if (targetRole == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "目标角色不能为空");
        }
        if (operatorId != null && operatorId.equals(targetUserId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "不能修改自己的角色");
        }
        if (targetRole == MemberRole.OWNER) {
            throw new BizException(ErrorCodes.FORBIDDEN,
                    "不能直接授予拥有者角色，请使用所有权转让接口");
        }
        MemberRole operatorRole = getRole(teamId, operatorId);
        // 平台超管可跨团队改任意非 OWNER 角色
        if (isPlatformAdmin()) {
            return;
        }
        if (operatorRole == null) {
            throw new BizException(ErrorCodes.FORBIDDEN, "你不是该团队成员");
        }
        if (!operatorRole.isAdminPlus()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅团队管理员及以上可修改成员角色");
        }
        // 严格低于操作者等级：ADMIN 只能设 MEMBER/READONLY；OWNER 可设 ADMIN/MEMBER/READONLY
        if (targetRole.getLevel() >= operatorRole.getLevel()) {
            throw new BizException(ErrorCodes.FORBIDDEN,
                    "不能把成员提升到与自己同级或更高的角色");
        }
    }

    /** 团队是否仍有多于一个 OWNER（用于转让/降级前的最后拥有者保护）。 */
    public boolean hasMultipleOwners(Long teamId) {
        return teamRepository.countByRole(teamId, MemberRole.OWNER.getCode()) > 1;
    }

    /** 取团队实体，不存在抛 404。 */
    public TeamEntity requireTeam(Long teamId) {
        TeamEntity team = teamRepository.findById(teamId);
        if (team == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "团队不存在: " + teamId);
        }
        return team;
    }
}
