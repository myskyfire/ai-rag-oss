package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ExternalMcpServerEntity;
import com.airag.infrastructure.mapper.ExternalMcpServerMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 外部 MCP Server 配置仓储（团队级隔离）。
 *
 * <p>所有读写都强制带 teamId，杜绝跨团队读写。serverId 虽为 UUID，
 * 查询/更新/删除仍以 (teamId, serverId) 复合定位。</p>
 */
@Repository
public class ExternalMcpServerRepository {

    private final ExternalMcpServerMapper mapper;

    public ExternalMcpServerRepository(ExternalMcpServerMapper mapper) {
        this.mapper = mapper;
    }

    /** 列出某团队的全部配置。teamId 为 null 时返回空，绝不退化成全表查询。 */
    public List<ExternalMcpServerEntity> findAll(Long teamId) {
        if (teamId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, teamId)
                .orderByAsc(ExternalMcpServerEntity::getCreatedAt));
    }

    /** 某团队启用的配置（供该团队 chat 工具聚合）。 */
    public List<ExternalMcpServerEntity> findActive(Long teamId) {
        if (teamId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, teamId)
                .eq(ExternalMcpServerEntity::getIsActive, 1)
                .orderByAsc(ExternalMcpServerEntity::getCreatedAt));
    }

    public ExternalMcpServerEntity findByServerId(Long teamId, String serverId) {
        if (teamId == null || serverId == null) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, teamId)
                .eq(ExternalMcpServerEntity::getServerId, serverId)
                .last("LIMIT 1"));
    }

    public ExternalMcpServerEntity insert(ExternalMcpServerEntity entity) {
        LocalDateTime now = LocalDateTime.now();
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(now);
        }
        if (entity.getUpdatedAt() == null) {
            entity.setUpdatedAt(now);
        }
        if (entity.getIsActive() == null) {
            entity.setIsActive(1);
        }
        if (entity.getTimeoutMs() == null) {
            entity.setTimeoutMs(10000);
        }
        if (entity.getLastStatus() == null) {
            entity.setLastStatus("unknown");
        }
        mapper.insert(entity);
        return entity;
    }

    public int update(ExternalMcpServerEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        // 用复合条件更新，防止 entity 的 teamId 被意外改写导致跨团队迁移
        return mapper.update(entity, new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, entity.getTeamId())
                .eq(ExternalMcpServerEntity::getServerId, entity.getServerId()));
    }

    /** 只更新连接状态字段，避免覆盖管理员正在编辑的配置。 */
    public int updateStatus(Long teamId, String serverId, String status, String error) {
        if (teamId == null) {
            return 0;
        }
        ExternalMcpServerEntity patch = new ExternalMcpServerEntity();
        patch.setLastStatus(status);
        patch.setLastError(error == null ? null : truncate(error, 512));
        patch.setLastCheckedAt(LocalDateTime.now());
        return mapper.update(patch, new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, teamId)
                .eq(ExternalMcpServerEntity::getServerId, serverId));
    }

    public int delete(Long teamId, String serverId) {
        if (teamId == null) {
            return 0;
        }
        return mapper.delete(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getTeamId, teamId)
                .eq(ExternalMcpServerEntity::getServerId, serverId));
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
