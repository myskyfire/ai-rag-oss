package com.airag.domain.team.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.RandomUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.enums.MemberRole;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.team.dto.CreateTeamCommand;
import com.airag.domain.team.dto.CreateTeamInviteCommand;
import com.airag.domain.team.dto.JoinTeamByInviteCommand;
import com.airag.domain.team.dto.TransferOwnerCommand;
import com.airag.domain.team.dto.UpdateMemberRoleCommand;
import com.airag.domain.team.vo.TeamInviteVO;
import com.airag.domain.team.vo.TeamMemberVO;
import com.airag.domain.team.vo.TeamVO;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamInviteEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import com.airag.infrastructure.entity.UserEntity;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 团队领域服务。
 *
 * <p>团队是用户自建的空间（不依赖组织架构），可表达项目组/兴趣组等任意语义。
 * 团队不公开列出，只能通过成员生成的邀请码加入；当前项目没有独立用户表数据，
 * 身份统一取 {@link UnifiedIdentityProvider}（登录用户），成员以 userId 直接关联，
 * 未来接入真实用户体系无需改模型。</p>
 */
@Service
public class TeamDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TeamDomainService.class);

    /** 邀请码字符集：去掉 O/0、I/1 等易混淆字符 */
    private static final String INVITE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int INVITE_CODE_LENGTH = 10;

    private final TeamRepository teamRepository;
    private final UnifiedIdentityProvider identityProvider;
    private final TeamAuthorizationService authorizationService;
    private final UserRepository userRepository;

    public TeamDomainService(TeamRepository teamRepository, UnifiedIdentityProvider identityProvider,
                             TeamAuthorizationService authorizationService, UserRepository userRepository) {
        this.teamRepository = teamRepository;
        this.identityProvider = identityProvider;
        this.authorizationService = authorizationService;
        this.userRepository = userRepository;
    }

    /** 创建团队：创建者自动成为 owner 成员。 */
    public TeamVO create(CreateTeamCommand command) {
        String name = command.getTeamName();
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "团队名称不能为空");
        }
        Long currentUserId = identityProvider.getCurrentUserId();
        if (currentUserId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录，无法创建团队");
        }

        TeamEntity entity = new TeamEntity();
        entity.setTeamCode("team-" + IdUtil.getSnowflakeNextIdStr());
        entity.setTeamName(name.trim());
        entity.setDescription(command.getDescription());
        entity.setOwnerId(currentUserId);
        entity.setStatus("active");
        TeamEntity saved = teamRepository.insert(entity);

        TeamMemberEntity owner = new TeamMemberEntity();
        owner.setTeamId(saved.getId());
        owner.setUserId(currentUserId);
        owner.setMemberRole("owner");
        owner.setStatus("active");
        teamRepository.join(owner);

        LOGGER.info("【团队】团队已创建 | teamId={} | teamCode={} | ownerId={}",
                saved.getId(), saved.getTeamCode(), currentUserId);
        return toVO(saved, currentUserId);
    }

    /** 退出团队；owner 不可退出（避免团队无主）。 */
    public void leave(Long teamId) {
        TeamEntity team = requireTeam(teamId);
        Long currentUserId = requireLogin();
        if (currentUserId.equals(team.getOwnerId())) {
            throw new BizException(ErrorCodes.CONFLICT, "团队创建者不能退出团队");
        }
        teamRepository.leave(teamId, currentUserId);
        LOGGER.info("【团队】用户退出团队 | teamId={} | userId={}", teamId, currentUserId);
    }

    /** 我加入的团队列表（含我创建的）。 */
    public List<TeamVO> listMyTeams() {
        Long currentUserId = identityProvider.getCurrentUserId();
        if (currentUserId == null) {
            return List.of();
        }
        return teamRepository.listByUser(currentUserId).stream()
                .map(t -> toVO(t, currentUserId))
                .collect(Collectors.toList());
    }

    /** 团队详情（仅成员可见）。 */
    public TeamVO get(Long teamId) {
        Long currentUserId = requireLogin();
        TeamEntity team = requireTeam(teamId);
        requireMember(teamId, currentUserId);
        return toVO(team, currentUserId);
    }

    /** 团队成员列表（仅成员可见）。 */
    public List<TeamMemberVO> listMembers(Long teamId) {
        requireMember(teamId, requireLogin());
        return teamRepository.listMembers(teamId).stream()
                .map(this::memberToVO)
                .collect(Collectors.toList());
    }

    // ==================== 角色管理（V1.4 四档） ====================

    /** 修改成员角色：ADMIN+ 可用，受防提权规则约束（不能提权到自己之上、不能改自己、不能直接授 OWNER）。 */
    public void updateMemberRole(Long teamId, Long targetUserId, UpdateMemberRoleCommand command) {
        Long operatorId = requireLogin();
        requireTeam(teamId);
        MemberRole targetRole = MemberRole.fromCodeOrNull(command.getMemberRole());
        // 统一授权服务负责全部防提权校验；非法角色码在此被拒（fail-closed）
        authorizationService.requireCanChangeRole(teamId, operatorId, targetUserId, targetRole);
        TeamMemberEntity target = teamRepository.findMembership(teamId, targetUserId);
        if (target == null || !"active".equals(target.getStatus())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "目标成员不存在");
        }
        teamRepository.updateMemberRole(teamId, targetUserId, targetRole.getCode());
        LOGGER.info("【团队】成员角色已变更 | teamId={} | target={} | role={} | operator={}",
                teamId, targetUserId, targetRole.getCode(), operatorId);
    }

    /** 移除成员：ADMIN+ 可用；不能移除 OWNER。 */
    public void removeMember(Long teamId, Long targetUserId) {
        Long operatorId = requireLogin();
        requireTeam(teamId);
        authorizationService.requireAdminPlus(teamId, operatorId);
        MemberRole targetRole = authorizationService.getRole(teamId, targetUserId);
        if (targetRole == MemberRole.OWNER) {
            throw new BizException(ErrorCodes.FORBIDDEN, "不能移除团队拥有者，请先转让所有权");
        }
        teamRepository.removeMember(teamId, targetUserId);
        LOGGER.info("【团队】成员已移除 | teamId={} | target={} | operator={}",
                teamId, targetUserId, operatorId);
    }

    /** 任命 ADMIN：仅 OWNER；不能任命自己（自己已是 OWNER）。 */
    public void appointAdmin(Long teamId, Long targetUserId) {
        Long operatorId = requireLogin();
        requireTeam(teamId);
        authorizationService.requireOwner(teamId, operatorId);
        TeamMemberEntity target = teamRepository.findMembership(teamId, targetUserId);
        if (target == null || !"active".equals(target.getStatus())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "目标成员不存在");
        }
        if (MemberRole.OWNER.getCode().equals(target.getMemberRole())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "该成员已是拥有者");
        }
        teamRepository.updateMemberRole(teamId, targetUserId, MemberRole.ADMIN.getCode());
        LOGGER.info("【团队】ADMIN 已任命 | teamId={} | target={} | operator={}",
                teamId, targetUserId, operatorId);
    }

    /** 撤销 ADMIN：仅 OWNER；降级为 MEMBER。 */
    public void revokeAdmin(Long teamId, Long targetUserId) {
        Long operatorId = requireLogin();
        requireTeam(teamId);
        authorizationService.requireOwner(teamId, operatorId);
        MemberRole targetRole = authorizationService.getRole(teamId, targetUserId);
        if (targetRole != MemberRole.ADMIN) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "目标成员不是管理员");
        }
        teamRepository.updateMemberRole(teamId, targetUserId, MemberRole.MEMBER.getCode());
        LOGGER.info("【团队】ADMIN 已撤销 | teamId={} | target={} | operator={}",
                teamId, targetUserId, operatorId);
    }

    /** 转让所有权：仅 OWNER，需显式确认；旧 owner 降为 ADMIN。 */
    public void transferOwnership(Long teamId, TransferOwnerCommand command) {
        Long operatorId = requireLogin();
        TeamEntity team = requireTeam(teamId);
        authorizationService.requireOwner(teamId, operatorId);
        if (command.getConfirm() == null || !command.getConfirm()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "转让所有权需要显式确认");
        }
        Long newOwnerId = command.getNewOwnerId();
        TeamMemberEntity target = newOwnerId == null ? null : teamRepository.findMembership(teamId, newOwnerId);
        if (target == null || !"active".equals(target.getStatus())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "新拥有者必须是团队在册成员");
        }
        // 旧 owner 降为 ADMIN，新 owner 升为 OWNER，同步更新团队 ownerId
        teamRepository.updateMemberRole(teamId, operatorId, MemberRole.ADMIN.getCode());
        teamRepository.updateMemberRole(teamId, newOwnerId, MemberRole.OWNER.getCode());
        team.setOwnerId(newOwnerId);
        teamRepository.updateById(team);
        LOGGER.info("【团队】所有权已转让 | teamId={} | from={} | to={}",
                teamId, operatorId, newOwnerId);
    }

    // ==================== 邀请码 ====================

    /** 生成邀请码：仅团队管理员及以上可生成（V1.4 收紧，普通成员不得拉人）。 */
    public TeamInviteVO createInvite(Long teamId, CreateTeamInviteCommand command) {
        Long currentUserId = requireLogin();
        TeamEntity team = requireTeam(teamId);
        if (isPersonalTeam(team)) {
            throw new BizException(ErrorCodes.FORBIDDEN,
                    "个人空间不对外开放，不能生成邀请码；需要协作请创建一个团队");
        }
        authorizationService.requireAdminPlus(teamId, currentUserId);

        int maxUses = command.getMaxUses() == null || command.getMaxUses() <= 0
                ? 0 : command.getMaxUses();
        Integer expireHours = command.getExpireHours();
        LocalDateTime expireAt = expireHours == null || expireHours <= 0
                ? null : LocalDateTime.now().plusHours(expireHours);

        TeamInviteEntity entity = new TeamInviteEntity();
        entity.setTeamId(teamId);
        entity.setInviteCode(generateUniqueCode());
        entity.setCreatedBy(currentUserId);
        entity.setMaxUses(maxUses);
        entity.setUsedCount(0);
        entity.setExpireAt(expireAt);
        entity.setAllowedEmail(normalizeEmailValue(command.getAllowedEmail()));
        entity.setAllowedEmailDomain(normalizeEmailDomain(command.getAllowedEmailDomain()));
        entity.setStatus("active");
        TeamInviteEntity saved = teamRepository.insertInvite(entity);
        // MyBatis-Plus insert 不会回填数据库默认值，手动补上便于前端立即展示
        saved.setCreatedAt(LocalDateTime.now());

        LOGGER.info("【团队】邀请码已生成 | teamId={} | inviteId={} | operator={}",
                teamId, saved.getId(), currentUserId);
        return inviteToVO(saved);
    }

    /** 团队邀请码列表（仅成员可见）。 */
    public List<TeamInviteVO> listInvites(Long teamId) {
        requireMember(teamId, requireLogin());
        return teamRepository.listInvitesByTeam(teamId).stream()
                .map(this::inviteToVO)
                .collect(Collectors.toList());
    }

    /** 停用邀请码：仅邀请发起人本人或团队创建者可停用。 */
    public void disableInvite(Long teamId, Long inviteId) {
        Long currentUserId = requireLogin();
        requireTeam(teamId);
        requireMember(teamId, currentUserId);
        TeamInviteEntity invite = requireInvite(inviteId, teamId);
        TeamEntity team = requireTeam(teamId);
        if (!currentUserId.equals(invite.getCreatedBy()) && !currentUserId.equals(team.getOwnerId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "只有邀请发起人或团队创建者可以停用该邀请码");
        }
        if ("disabled".equals(invite.getStatus())) {
            return;
        }
        teamRepository.disableInvite(inviteId);
        LOGGER.info("【团队】邀请码已停用 | teamId={} | inviteId={} | operator={}",
                teamId, inviteId, currentUserId);
    }

    /** 凭邀请码加入团队；不暴露团队发现列表。 */
    public TeamVO joinByInvite(JoinTeamByInviteCommand command) {
        Long currentUserId = requireLogin();
        String code = command.getInviteCode();
        if (code == null || code.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "邀请码不能为空");
        }
        TeamInviteEntity invite = teamRepository.findInviteByCode(code);
        if (invite == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "邀请码无效");
        }
        if (!"active".equals(invite.getStatus())) {
            throw new BizException(ErrorCodes.CONFLICT, "邀请码已停用");
        }
        if (invite.getExpireAt() != null && invite.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCodes.CONFLICT, "邀请码已过期");
        }
        int maxUses = invite.getMaxUses() == null ? 0 : invite.getMaxUses();
        int usedCount = invite.getUsedCount() == null ? 0 : invite.getUsedCount();
        if (maxUses > 0 && usedCount >= maxUses) {
            throw new BizException(ErrorCodes.CONFLICT, "邀请码使用次数已达上限");
        }
        // 邮箱绑定校验：邀请码限定了邮箱/域名时，当前用户必须匹配（防邀请码被转发滥用）
        verifyEmailBinding(invite, currentUserId);

        TeamEntity team = requireTeam(invite.getTeamId());
        if (isPersonalTeam(team)) {
            throw new BizException(ErrorCodes.FORBIDDEN,
                    "该邀请码指向个人空间，个人空间不接收新成员；如需协作请加入对应团队");
        }
        if (teamRepository.isActiveMember(team.getId(), currentUserId)) {
            return toVO(team, currentUserId);
        }

        TeamMemberEntity member = new TeamMemberEntity();
        member.setTeamId(team.getId());
        member.setUserId(currentUserId);
        member.setMemberRole("member");
        member.setStatus("active");
        teamRepository.join(member);
        teamRepository.incrementInviteUsed(invite.getId());
        LOGGER.info("【团队】用户凭邀请码加入团队 | teamId={} | inviteId={} | userId={}",
                team.getId(), invite.getId(), currentUserId);
        return toVO(team, currentUserId);
    }

    /** 校验当前用户是否为指定团队的在册成员；供 KB 创建绑定团队时调用。 */
    public boolean isCurrentUserMember(Long teamId) {
        return teamRepository.isActiveMember(teamId, identityProvider.getCurrentUserId());
    }

    /**
     * 纯查询指定团队的 owner 是否为给定用户（无成员/登录校验）。
     * 供知识库建库判定"当前工作空间是不是本人 owner 的空间"使用。
     */
    public boolean isOwner(Long teamId, Long userId) {
        if (teamId == null || userId == null) {
            return false;
        }
        TeamEntity team = teamRepository.findById(teamId);
        return team != null && userId.equals(team.getOwnerId());
    }

    /**
     * 校验邀请码的邮箱绑定。两个限制都为空时直接放行（存量行为）。
     * 限定了邮箱/域名但当前用户无邮箱时拒绝，避免绕过。
     */
    private void verifyEmailBinding(TeamInviteEntity invite, Long userId) {
        String allowedEmail = normalizeEmailValue(invite.getAllowedEmail());
        String allowedDomain = normalizeEmailDomain(invite.getAllowedEmailDomain());
        if (allowedEmail == null && allowedDomain == null) {
            return;
        }
        UserEntity user = userRepository.findById(userId);
        String email = user == null || user.getEmail() == null ? null : user.getEmail().trim().toLowerCase();
        if (email == null || email.isBlank()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "该邀请码限定了邮箱，请先完善账号邮箱后重试");
        }
        if (!emailMatchesBinding(email, allowedEmail, allowedDomain)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "邮箱与邀请码限定的邮箱/域名不匹配");
        }
    }

    /**
     * 邮箱是否匹配邀请码绑定。纯函数，便于单测。
     * 两个限制都为空时恒为 true（不限）；精确邮箱与域名同时存在时都要满足。
     */
    static boolean emailMatchesBinding(String rawEmail, String rawAllowedEmail, String rawAllowedDomain) {
        String allowedEmail = normalizeEmailValue(rawAllowedEmail);
        String allowedDomain = normalizeEmailDomain(rawAllowedDomain);
        if (allowedEmail == null && allowedDomain == null) {
            return true;
        }
        String email = rawEmail == null ? null : rawEmail.trim().toLowerCase();
        if (email == null || email.isBlank()) {
            return false;
        }
        if (allowedEmail != null && !allowedEmail.equals(email)) {
            return false;
        }
        return allowedDomain == null || email.endsWith("@" + allowedDomain);
    }

    private static String normalizeEmailValue(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase();
    }

    /** 域名规范化：允许用户输入 @company.com 或 company.com，统一存 company.com。 */
    private static String normalizeEmailDomain(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String domain = value.trim().toLowerCase();
        if (domain.startsWith("@")) {
            domain = domain.substring(1);
        }
        return domain.isBlank() ? null : domain;
    }

    private String generateUniqueCode() {
        for (int i = 0; i < 5; i++) {
            String code = RandomUtil.randomString(INVITE_CHARS, INVITE_CODE_LENGTH);
            if (teamRepository.findInviteByCode(code) == null) {
                return code;
            }
        }
        throw new BizException(ErrorCodes.CONFLICT, "邀请码生成失败，请重试");
    }

    private TeamInviteEntity requireInvite(Long inviteId, Long teamId) {
        TeamInviteEntity invite = teamRepository.findInviteById(inviteId);
        if (invite == null || !teamId.equals(invite.getTeamId())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "邀请码不存在");
        }
        return invite;
    }

    private TeamEntity requireTeam(Long teamId) {
        TeamEntity team = teamRepository.findById(teamId);
        if (team == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "团队不存在: " + teamId);
        }
        return team;
    }

    /**
     * 判断是否为个人空间（注册时自动创建的个人团队，teamCode 以 personal- 开头）。
     *
     * <p>个人空间私有、只有 owner 一人，不允许生成邀请码、也不允许通过邀请码把外人拉进来。
     * 需要协作时必须另建协作团队——这是个人空间与协作团队职责分离的模型约定。</p>
     */
    private boolean isPersonalTeam(TeamEntity team) {
        String code = team != null ? team.getTeamCode() : null;
        return code != null && code.startsWith("personal-");
    }

    /**
     * 按 id 判断是否为个人空间（供知识库等跨领域校验复用）。
     * 个人空间不是协作团队，不能作为团队知识库的归属。
     */
    public boolean isPersonalTeamById(Long teamId) {
        if (teamId == null) {
            return false;
        }
        return isPersonalTeam(teamRepository.findById(teamId));
    }

    private Long requireLogin() {
        Long id = identityProvider.getCurrentUserId();
        if (id == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        return id;
    }

    /** 校验登录用户是团队在册成员，否则 403（团队不对非成员暴露任何信息）。 */
    private void requireMember(Long teamId, Long userId) {
        if (!teamRepository.isActiveMember(teamId, userId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "你不是该团队成员");
        }
    }

    private TeamVO toVO(TeamEntity entity, Long currentUserId) {
        TeamVO vo = new TeamVO();
        vo.setId(entity.getId());
        vo.setTeamCode(entity.getTeamCode());
        vo.setTeamName(entity.getTeamName());
        vo.setOwnerId(entity.getOwnerId());
        vo.setDescription(entity.getDescription());
        vo.setStatus(entity.getStatus());
        vo.setMemberCount(teamRepository.countMembers(entity.getId()));
        TeamMemberEntity membership = currentUserId == null ? null
                : teamRepository.findMembership(entity.getId(), currentUserId);
        vo.setMyRole(membership != null && "active".equals(membership.getStatus())
                ? membership.getMemberRole() : null);
        return vo;
    }

    private TeamMemberVO memberToVO(TeamMemberEntity entity) {
        TeamMemberVO vo = new TeamMemberVO();
        vo.setId(entity.getId());
        vo.setTeamId(entity.getTeamId());
        vo.setUserId(entity.getUserId());
        vo.setMemberRole(entity.getMemberRole());
        vo.setStatus(entity.getStatus());
        // 补齐可读身份：优先显示名（如「张三」），登录名作为唯一标识防重名。
        // 配置文件的 admin（userId=0）不在 sys_user 表中，查不到时回退到占位展示。
        UserEntity user = userRepository.findById(entity.getUserId());
        if (user != null) {
            String display = user.getDisplayName();
            vo.setDisplayName(display != null && !display.isBlank() ? display : user.getUserName());
            vo.setUserName(user.getUserName());
        } else if (entity.getUserId() != null && entity.getUserId() == 0L) {
            // 配置文件 admin（userId=0）不在 sys_user 表，按登录态一致口径兜底
            vo.setDisplayName("管理员");
            vo.setUserName("admin");
        }
        return vo;
    }

    private TeamInviteVO inviteToVO(TeamInviteEntity entity) {
        TeamInviteVO vo = new TeamInviteVO();
        vo.setId(entity.getId());
        vo.setTeamId(entity.getTeamId());
        vo.setInviteCode(entity.getInviteCode());
        vo.setCreatedBy(entity.getCreatedBy());
        vo.setMaxUses(entity.getMaxUses());
        vo.setUsedCount(entity.getUsedCount());
        vo.setExpireAt(entity.getExpireAt());
        vo.setAllowedEmail(entity.getAllowedEmail());
        vo.setAllowedEmailDomain(entity.getAllowedEmailDomain());
        vo.setStatus(entity.getStatus());
        vo.setCreatedAt(entity.getCreatedAt());
        return vo;
    }
}
