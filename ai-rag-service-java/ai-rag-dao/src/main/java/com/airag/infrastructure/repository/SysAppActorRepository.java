package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.SysAppActorEntity;
import com.airag.infrastructure.mapper.SysAppActorMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 应用行为主体（数字员工/服务账号）数据访问层。 */
@Repository
public class SysAppActorRepository {

    private final SysAppActorMapper mapper;

    public SysAppActorRepository(SysAppActorMapper mapper) {
        this.mapper = mapper;
    }

    public List<SysAppActorEntity> findByApp(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<SysAppActorEntity>()
                .eq(SysAppActorEntity::getAppId, appId)
                .orderByAsc(SysAppActorEntity::getCreatedAt));
    }

    /** 只取 active 主体，供 token 换取时解析 actor。 */
    public List<SysAppActorEntity> findActiveByApp(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<SysAppActorEntity>()
                .eq(SysAppActorEntity::getAppId, appId)
                .eq(SysAppActorEntity::getStatus, "active"));
    }

    public SysAppActorEntity findById(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    /** 归属校验：主体必须属于指定应用（防跨应用篡改）。 */
    public SysAppActorEntity findByIdAndApp(Long id, Long appId) {
        if (id == null || appId == null) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SysAppActorEntity>()
                .eq(SysAppActorEntity::getId, id)
                .eq(SysAppActorEntity::getAppId, appId));
    }

    /** 按 actorId 在指定应用下查（权威解析 actor 用）。 */
    public SysAppActorEntity findByActorId(Long appId, String actorType, String actorId) {
        if (appId == null || actorId == null || actorId.isBlank()) {
            return null;
        }
        LambdaQueryWrapper<SysAppActorEntity> q = new LambdaQueryWrapper<SysAppActorEntity>()
                .eq(SysAppActorEntity::getAppId, appId)
                .eq(SysAppActorEntity::getActorId, actorId);
        if (actorType != null && !actorType.isBlank()) {
            q.eq(SysAppActorEntity::getActorType, actorType);
        }
        return mapper.selectOne(q);
    }

    public SysAppActorEntity insert(SysAppActorEntity entity) {
        entity.setCreatedAt(LocalDateTime.now());
        if (entity.getStatus() == null || entity.getStatus().isBlank()) {
            entity.setStatus("active");
        }
        if (entity.getDelegationMode() == null || entity.getDelegationMode().isBlank()) {
            entity.setDelegationMode("direct");
        }
        mapper.insert(entity);
        return entity;
    }

    public void update(SysAppActorEntity entity) {
        mapper.updateById(entity);
    }

    public boolean deleteByIdAndApp(Long id, Long appId) {
        SysAppActorEntity entity = findByIdAndApp(id, appId);
        if (entity == null) {
            return false;
        }
        return mapper.deleteById(id) > 0;
    }

    public void deleteByAppId(Long appId) {
        mapper.delete(new LambdaQueryWrapper<SysAppActorEntity>()
                .eq(SysAppActorEntity::getAppId, appId));
    }
}
