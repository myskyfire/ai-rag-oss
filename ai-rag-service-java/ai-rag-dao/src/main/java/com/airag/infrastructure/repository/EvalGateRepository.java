package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.EvalGateEntity;
import com.airag.infrastructure.mapper.EvalGateMapper;
import org.springframework.stereotype.Repository;

/**
 * 评测质量门禁数据访问层。按知识库唯一，upsert 维护。
 */
@Repository
public class EvalGateRepository {

    private final EvalGateMapper mapper;

    public EvalGateRepository(EvalGateMapper mapper) {
        this.mapper = mapper;
    }

    public EvalGateEntity findByKbId(Long kbId) {
        return mapper.selectOne(new LambdaQueryWrapper<EvalGateEntity>()
                .eq(EvalGateEntity::getKbId, kbId)
                .last("limit 1"));
    }

    public void insert(EvalGateEntity entity) {
        mapper.insert(entity);
    }

    public void upsert(EvalGateEntity entity) {
        EvalGateEntity existing = findByKbId(entity.getKbId());
        if (existing != null) {
            mapper.update(null, new LambdaUpdateWrapper<EvalGateEntity>()
                    .eq(EvalGateEntity::getId, existing.getId())
                    .set(EvalGateEntity::getPolicyJson, entity.getPolicyJson())
                    .set(EvalGateEntity::getReportOnly, entity.getReportOnly())
                    .set(EvalGateEntity::getCreatedBy, entity.getCreatedBy())
                    .set(EvalGateEntity::getUpdatedAt, entity.getUpdatedAt()));
        } else {
            mapper.insert(entity);
        }
    }
}
