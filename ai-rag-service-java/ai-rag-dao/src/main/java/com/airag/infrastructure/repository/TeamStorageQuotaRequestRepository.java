package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TeamStorageQuotaRequestEntity;
import com.airag.infrastructure.mapper.TeamStorageQuotaRequestMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 团队存储额度扩容申请单仓储。 */
@Repository
public class TeamStorageQuotaRequestRepository {

    private final TeamStorageQuotaRequestMapper mapper;

    public TeamStorageQuotaRequestRepository(TeamStorageQuotaRequestMapper mapper) {
        this.mapper = mapper;
    }

    public TeamStorageQuotaRequestEntity findById(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    /** 某团队是否有待处理申请（防止重复提交）。 */
    public boolean hasPending(Long teamId) {
        if (teamId == null) {
            return false;
        }
        Long count = mapper.selectCount(new LambdaQueryWrapper<TeamStorageQuotaRequestEntity>()
                .eq(TeamStorageQuotaRequestEntity::getTeamId, teamId)
                .eq(TeamStorageQuotaRequestEntity::getStatus, TeamStorageQuotaRequestEntity.STATUS_PENDING));
        return count != null && count > 0;
    }

    /**
     * 列表查询：status 非空时按状态过滤，否则全部；按提交时间倒序。
     */
    public List<TeamStorageQuotaRequestEntity> list(String status) {
        LambdaQueryWrapper<TeamStorageQuotaRequestEntity> q = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            q.eq(TeamStorageQuotaRequestEntity::getStatus, status);
        }
        q.orderByDesc(TeamStorageQuotaRequestEntity::getCreatedAt);
        return mapper.selectList(q);
    }

    /** 某团队的申请历史（按提交时间倒序）。 */
    public List<TeamStorageQuotaRequestEntity> listByTeam(Long teamId) {
        if (teamId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<TeamStorageQuotaRequestEntity>()
                .eq(TeamStorageQuotaRequestEntity::getTeamId, teamId)
                .orderByDesc(TeamStorageQuotaRequestEntity::getCreatedAt));
    }

    public TeamStorageQuotaRequestEntity save(TeamStorageQuotaRequestEntity entity) {
        if (entity.getId() == null) {
            entity.setCreatedAt(LocalDateTime.now());
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
        return entity;
    }
}
