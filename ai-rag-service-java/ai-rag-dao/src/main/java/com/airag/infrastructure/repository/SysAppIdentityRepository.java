package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.SysAppIdentityEntity;
import com.airag.infrastructure.mapper.SysAppIdentityMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 外部身份映射数据访问层。 */
@Repository
public class SysAppIdentityRepository {

    private final SysAppIdentityMapper mapper;

    public SysAppIdentityRepository(SysAppIdentityMapper mapper) {
        this.mapper = mapper;
    }

    public List<SysAppIdentityEntity> findByApp(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<SysAppIdentityEntity>()
                .eq(SysAppIdentityEntity::getAppId, appId)
                .orderByAsc(SysAppIdentityEntity::getCreatedAt));
    }

    public List<SysAppIdentityEntity> findActiveByApp(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<SysAppIdentityEntity>()
                .eq(SysAppIdentityEntity::getAppId, appId)
                .eq(SysAppIdentityEntity::getStatus, "active"));
    }

    /** 按外部用户查 active 映射（权威解析 internalUserId 用）。 */
    public SysAppIdentityEntity findByExternalUser(Long appId, String externalUserId) {
        if (appId == null || externalUserId == null || externalUserId.isBlank()) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SysAppIdentityEntity>()
                .eq(SysAppIdentityEntity::getAppId, appId)
                .eq(SysAppIdentityEntity::getExternalUserId, externalUserId)
                .eq(SysAppIdentityEntity::getStatus, "active"));
    }

    public SysAppIdentityEntity findById(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    public SysAppIdentityEntity findByIdAndApp(Long id, Long appId) {
        if (id == null || appId == null) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SysAppIdentityEntity>()
                .eq(SysAppIdentityEntity::getId, id)
                .eq(SysAppIdentityEntity::getAppId, appId));
    }

    public SysAppIdentityEntity insert(SysAppIdentityEntity entity) {
        entity.setCreatedAt(LocalDateTime.now());
        if (entity.getStatus() == null || entity.getStatus().isBlank()) {
            entity.setStatus("active");
        }
        mapper.insert(entity);
        return entity;
    }

    public void update(SysAppIdentityEntity entity) {
        mapper.updateById(entity);
    }

    public boolean deleteByIdAndApp(Long id, Long appId) {
        SysAppIdentityEntity entity = findByIdAndApp(id, appId);
        if (entity == null) {
            return false;
        }
        return mapper.deleteById(id) > 0;
    }

    public void deleteByAppId(Long appId) {
        mapper.delete(new LambdaQueryWrapper<SysAppIdentityEntity>()
                .eq(SysAppIdentityEntity::getAppId, appId));
    }
}
