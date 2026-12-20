package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import com.airag.infrastructure.mapper.ExternalIdentityMapMapper;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 外部身份映射数据访问层（DAO 只操作 Entity）。
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Repository
public class ExternalIdentityMapRepository {

    private final ExternalIdentityMapMapper mapper;

    public ExternalIdentityMapRepository(ExternalIdentityMapMapper mapper) {
        this.mapper = mapper;
    }

    /** 按 sourceType + 外部 ID 集合批量查映射（供检索 ACL 判定）。 */
    public List<ExternalIdentityMapEntity> findByExternalIds(String sourceType, String identityType,
                                                             Collection<String> externalIds) {
        if (externalIds == null || externalIds.isEmpty()) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<ExternalIdentityMapEntity> qw = new LambdaQueryWrapper<>();
        qw.eq(ExternalIdentityMapEntity::getSourceType, sourceType)
          .eq(ExternalIdentityMapEntity::getIdentityType, identityType)
          .in(ExternalIdentityMapEntity::getExternalId, externalIds);
        return mapper.selectList(qw);
    }

    /** 管理端列表：可按 type/identityType 过滤，未映射与待复核排在前面。 */
    public List<ExternalIdentityMapEntity> listAll(String sourceType, Boolean onlyUnmapped) {
        LambdaQueryWrapper<ExternalIdentityMapEntity> qw = new LambdaQueryWrapper<>();
        if (sourceType != null && !sourceType.isBlank()) {
            qw.eq(ExternalIdentityMapEntity::getSourceType, sourceType);
        }
        if (Boolean.TRUE.equals(onlyUnmapped)) {
            qw.isNull(ExternalIdentityMapEntity::getPlatformId);
        }
        qw.orderByAsc(ExternalIdentityMapEntity::getIdentityType)
          .orderByAsc(ExternalIdentityMapEntity::getExternalId);
        return mapper.selectList(qw);
    }

    public ExternalIdentityMapEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public ExternalIdentityMapEntity findOne(String sourceType, String identityType, String externalId) {
        LambdaQueryWrapper<ExternalIdentityMapEntity> qw = new LambdaQueryWrapper<>();
        qw.eq(ExternalIdentityMapEntity::getSourceType, sourceType)
          .eq(ExternalIdentityMapEntity::getIdentityType, identityType)
          .eq(ExternalIdentityMapEntity::getExternalId, externalId);
        return mapper.selectOne(qw);
    }

    public void save(ExternalIdentityMapEntity entity) {
        LocalDateTime now = LocalDateTime.now();
        if (entity.getId() == null) {
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            mapper.insert(entity);
        } else {
            entity.setUpdatedAt(now);
            mapper.updateById(entity);
        }
    }

    public void deleteById(Long id) {
        mapper.deleteById(id);
    }
}
