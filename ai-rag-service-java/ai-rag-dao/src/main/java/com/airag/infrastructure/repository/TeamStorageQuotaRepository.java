package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TeamStorageQuotaEntity;
import com.airag.infrastructure.mapper.TeamStorageQuotaMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 团队存储额度仓储（每团队一行）。 */
@Repository
public class TeamStorageQuotaRepository {

    private final TeamStorageQuotaMapper mapper;

    public TeamStorageQuotaRepository(TeamStorageQuotaMapper mapper) {
        this.mapper = mapper;
    }

    /** 查某团队的额度配置；未配置返回 null（调用方用默认值兜底）。 */
    public TeamStorageQuotaEntity findByTeamId(Long teamId) {
        return teamId == null ? null : mapper.selectById(teamId);
    }

    /** 查所有已配置额度的团队。 */
    public List<TeamStorageQuotaEntity> findAll() {
        return mapper.selectList(null);
    }

    /** 新增或更新某团队额度配置。 */
    public void save(TeamStorageQuotaEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        if (mapper.selectById(entity.getTeamId()) == null) {
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
    }
}
