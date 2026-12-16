package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ExternalMcpServerEntity;
import com.airag.infrastructure.mapper.ExternalMcpServerMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 外部 MCP Server 配置仓储。全局配置（非按用户隔离），管理员统一维护。 */
@Repository
public class ExternalMcpServerRepository {

    private final ExternalMcpServerMapper mapper;

    public ExternalMcpServerRepository(ExternalMcpServerMapper mapper) {
        this.mapper = mapper;
    }

    public List<ExternalMcpServerEntity> findAll() {
        return mapper.selectList(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .orderByAsc(ExternalMcpServerEntity::getCreatedAt));
    }

    public List<ExternalMcpServerEntity> findActive() {
        return mapper.selectList(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getIsActive, 1)
                .orderByAsc(ExternalMcpServerEntity::getCreatedAt));
    }

    public ExternalMcpServerEntity findByServerId(String serverId) {
        return mapper.selectOne(new LambdaQueryWrapper<ExternalMcpServerEntity>()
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
        return mapper.updateById(entity);
    }

    /** 只更新连接状态字段，避免覆盖管理员正在编辑的配置。 */
    public int updateStatus(String serverId, String status, String error) {
        ExternalMcpServerEntity patch = new ExternalMcpServerEntity();
        patch.setLastStatus(status);
        patch.setLastError(error == null ? null : truncate(error, 512));
        patch.setLastCheckedAt(LocalDateTime.now());
        return mapper.update(patch, new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getServerId, serverId));
    }

    public int delete(String serverId) {
        return mapper.delete(new LambdaQueryWrapper<ExternalMcpServerEntity>()
                .eq(ExternalMcpServerEntity::getServerId, serverId));
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
