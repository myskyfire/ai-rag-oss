package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TrialQuotaEntity;
import com.airag.infrastructure.mapper.TrialQuotaMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 平台试用额度配置仓储。 */
@Repository
public class TrialQuotaRepository {

    private final TrialQuotaMapper mapper;

    public TrialQuotaRepository(TrialQuotaMapper mapper) {
        this.mapper = mapper;
    }

    public List<TrialQuotaEntity> findAll() {
        return mapper.selectList(new LambdaQueryWrapper<TrialQuotaEntity>()
                .orderByAsc(TrialQuotaEntity::getModelType));
    }

    public TrialQuotaEntity findByType(String modelType) {
        if (modelType == null || modelType.isBlank()) return null;
        return mapper.selectOne(new LambdaQueryWrapper<TrialQuotaEntity>()
                .eq(TrialQuotaEntity::getModelType, modelType)
                .last("limit 1"));
    }

    public TrialQuotaEntity insert(TrialQuotaEntity entity) {
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.insert(entity);
        return entity;
    }

    public void update(TrialQuotaEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(entity);
    }

    public void delete(Long id) {
        mapper.deleteById(id);
    }
}
