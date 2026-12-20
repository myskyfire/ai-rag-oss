package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamInviteEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.mapper.TeamInviteMapper;
import com.airag.infrastructure.mapper.TeamMapper;
import com.airag.infrastructure.mapper.TeamMemberMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 团队与团队成员仓储。 */
@Repository
public class TeamRepository {

    private final TeamMapper teamMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final TeamInviteMapper teamInviteMapper;

    public TeamRepository(TeamMapper teamMapper, TeamMemberMapper teamMemberMapper,
                          TeamInviteMapper teamInviteMapper) {
        this.teamMapper = teamMapper;
        this.teamMemberMapper = teamMemberMapper;
        this.teamInviteMapper = teamInviteMapper;
    }

    // ==================== 团队 ====================

    public TeamEntity insert(TeamEntity entity) {
        teamMapper.insert(entity);
        return entity;
    }

    public TeamEntity findById(Long id) {
        return id == null ? null : teamMapper.selectById(id);
    }

    public TeamEntity findByCode(String teamCode) {
        if (teamCode == null || teamCode.isBlank()) {
            return null;
        }
        return teamMapper.selectOne(new LambdaQueryWrapper<TeamEntity>()
                .eq(TeamEntity::getTeamCode, teamCode));
    }

    /** 列出所有团队（平台管理员视图，含各状态）。 */
    public List<TeamEntity> listAll() {
        return teamMapper.selectList(new LambdaQueryWrapper<TeamEntity>()
                .orderByAsc(TeamEntity::getId));
    }

    /** 我加入的启用团队（经成员表关联）。 */
    public List<TeamEntity> listByUser(Long userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        List<TeamMemberEntity> memberships = teamMemberMapper.selectList(
                new LambdaQueryWrapper<TeamMemberEntity>()
                        .eq(TeamMemberEntity::getUserId, userId)
                        .eq(TeamMemberEntity::getStatus, "active"));
        if (memberships.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> teamIds = memberships.stream().map(TeamMemberEntity::getTeamId).toList();
        return teamMapper.selectList(new LambdaQueryWrapper<TeamEntity>()
                .in(TeamEntity::getId, teamIds)
                .eq(TeamEntity::getStatus, "active")
                .orderByAsc(TeamEntity::getId));
    }

    public void updateById(TeamEntity entity) {
        teamMapper.updateById(entity);
    }

    /** 只更新团队策略 JSON（避免整行覆盖）。 */
    public void updateSettings(Long teamId, String settings) {
        teamMapper.update(null, new LambdaUpdateWrapper<TeamEntity>()
                .eq(TeamEntity::getId, teamId)
                .set(TeamEntity::getSettings, settings));
    }

    // ==================== 成员 ====================

    public TeamMemberEntity findMembership(Long teamId, Long userId) {
        return teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getUserId, userId));
    }

    /**
     * 解析用户在指定团队的成员角色（仅 active）。
     *
     * <p>成员表无记录时回退到团队 owner_id 判断，兼容配置 admin 等不在 sys_user 中的账号。
     * 返回 owner / admin / member / readonly，均无法命中时返回 null（前端按只读兜底）。</p>
     */
    public String resolveTeamRole(Long teamId, Long userId) {
        if (teamId == null || userId == null) {
            return null;
        }
        TeamMemberEntity membership = teamMemberMapper.selectOne(
                new LambdaQueryWrapper<TeamMemberEntity>()
                        .eq(TeamMemberEntity::getTeamId, teamId)
                        .eq(TeamMemberEntity::getUserId, userId)
                        .eq(TeamMemberEntity::getStatus, "active")
                        .last("limit 1"));
        if (membership != null && membership.getMemberRole() != null) {
            return membership.getMemberRole();
        }
        TeamEntity team = teamMapper.selectById(teamId);
        if (team != null && userId.equals(team.getOwnerId())) {
            return "owner";
        }
        return null;
    }

    /** 加入团队：已存在记录则恢复为 active，否则新增。 */
    public TeamMemberEntity join(TeamMemberEntity entity) {
        TeamMemberEntity existing = findMembership(entity.getTeamId(), entity.getUserId());
        if (existing != null) {
            teamMemberMapper.update(null, new LambdaUpdateWrapper<TeamMemberEntity>()
                    .eq(TeamMemberEntity::getId, existing.getId())
                    .set(TeamMemberEntity::getStatus, "active"));
            existing.setStatus("active");
            return existing;
        }
        teamMemberMapper.insert(entity);
        return entity;
    }

    /** 退出团队（逻辑：status=left）。 */
    public void leave(Long teamId, Long userId) {
        teamMemberMapper.update(null, new LambdaUpdateWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getUserId, userId)
                .set(TeamMemberEntity::getStatus, "left"));
    }

    /** 判断是否是在册成员（active）。 */
    public boolean isActiveMember(Long teamId, Long userId) {
        if (teamId == null || userId == null) {
            return false;
        }
        return teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getUserId, userId)
                .eq(TeamMemberEntity::getStatus, "active")) > 0;
    }

    public List<TeamMemberEntity> listMembers(Long teamId) {
        return teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getStatus, "active")
                .orderByAsc(TeamMemberEntity::getId));
    }

    public long countMembers(Long teamId) {
        return teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getStatus, "active"));
    }

    /** 改成员角色（单字段更新，避免整行覆盖）。 */
    public void updateMemberRole(Long teamId, Long userId, String role) {
        teamMemberMapper.update(null, new LambdaUpdateWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getUserId, userId)
                .set(TeamMemberEntity::getMemberRole, role));
    }

    /** 移除成员（逻辑：status=left）。 */
    public void removeMember(Long teamId, Long userId) {
        teamMemberMapper.update(null, new LambdaUpdateWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getUserId, userId)
                .set(TeamMemberEntity::getStatus, "left"));
    }

    /** 统计团队某角色的在册成员数（用于防止最后一个 OWNER 被降级）。 */
    public long countByRole(Long teamId, String role) {
        return teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMemberEntity>()
                .eq(TeamMemberEntity::getTeamId, teamId)
                .eq(TeamMemberEntity::getMemberRole, role)
                .eq(TeamMemberEntity::getStatus, "active"));
    }

    // ==================== 邀请码 ====================

    public TeamInviteEntity insertInvite(TeamInviteEntity entity) {
        teamInviteMapper.insert(entity);
        return entity;
    }

    public TeamInviteEntity findInviteByCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return teamInviteMapper.selectOne(new LambdaQueryWrapper<TeamInviteEntity>()
                .eq(TeamInviteEntity::getInviteCode, code.trim().toUpperCase()));
    }

    public TeamInviteEntity findInviteById(Long id) {
        return id == null ? null : teamInviteMapper.selectById(id);
    }

    /** 团队的邀请码列表（含已停用，便于成员查看历史）。 */
    public List<TeamInviteEntity> listInvitesByTeam(Long teamId) {
        return teamInviteMapper.selectList(new LambdaQueryWrapper<TeamInviteEntity>()
                .eq(TeamInviteEntity::getTeamId, teamId)
                .orderByDesc(TeamInviteEntity::getId));
    }

    /** 原子累加使用次数。 */
    public void incrementInviteUsed(Long inviteId) {
        teamInviteMapper.update(null, new LambdaUpdateWrapper<TeamInviteEntity>()
                .eq(TeamInviteEntity::getId, inviteId)
                .setSql("used_count = used_count + 1"));
    }

    public void disableInvite(Long inviteId) {
        teamInviteMapper.update(null, new LambdaUpdateWrapper<TeamInviteEntity>()
                .eq(TeamInviteEntity::getId, inviteId)
                .set(TeamInviteEntity::getStatus, "disabled"));
    }
}
