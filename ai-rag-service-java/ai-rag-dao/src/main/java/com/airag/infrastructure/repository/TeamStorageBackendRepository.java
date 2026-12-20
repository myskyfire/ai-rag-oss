package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TeamStorageBackendEntity;
import com.airag.infrastructure.mapper.TeamStorageBackendMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 团队级 S3 存储后端仓储（每团队一行）。
 *
 * <p> AK/SK 以密文形式进出仓储，加解密由应用层的 ApiKeyResolver 负责。</p>
 */
@Repository
public class TeamStorageBackendRepository {

    private final TeamStorageBackendMapper mapper;

    public TeamStorageBackendRepository(TeamStorageBackendMapper mapper) {
        this.mapper = mapper;
    }

    /** 查某团队后端配置；未配置返回 null。 */
    public TeamStorageBackendEntity findByTeamId(Long teamId) {
        return teamId == null ? null : mapper.selectById(teamId);
    }

    /** 查所有已配置后端的团队。 */
    public List<TeamStorageBackendEntity> findAll() {
        return mapper.selectList(null);
    }

    /** 新增或更新某团队后端配置。 */
    public void save(TeamStorageBackendEntity entity) {
        if (mapper.selectById(entity.getTeamId()) == null) {
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
    }

    /** 删除某团队后端配置（回落默认后端）。 */
    public void deleteByTeamId(Long teamId) {
        if (teamId != null) {
            mapper.deleteById(teamId);
        }
    }
}
