package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.EvalBaselineEntity;
import com.airag.infrastructure.mapper.EvalBaselineMapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

/**
 * 评测基线数据访问层。基线为不可变快照，promote 后按 scope upsert。
 */
@Repository
public class EvalBaselineRepository {

    private final EvalBaselineMapper mapper;

    public EvalBaselineRepository(EvalBaselineMapper mapper) {
        this.mapper = mapper;
    }

    public EvalBaselineEntity findByScope(Long kbId, Long datasetId, String configScope) {
        return mapper.selectOne(new LambdaQueryWrapper<EvalBaselineEntity>()
                .eq(EvalBaselineEntity::getKbId, kbId)
                .eq(EvalBaselineEntity::getDatasetId, datasetId)
                .eq(EvalBaselineEntity::getConfigScope, configScope)
                .last("limit 1"));
    }

    public void insert(EvalBaselineEntity entity) {
        mapper.insert(entity);
    }

    public void upsert(EvalBaselineEntity entity) {
        EvalBaselineEntity existing = findByScope(entity.getKbId(), entity.getDatasetId(), entity.getConfigScope());
        if (existing != null) {
            mapper.update(null, new LambdaUpdateWrapper<EvalBaselineEntity>()
                    .eq(EvalBaselineEntity::getId, existing.getId())
                    .set(EvalBaselineEntity::getTaskId, entity.getTaskId())
                    .set(EvalBaselineEntity::getPromotedBy, entity.getPromotedBy())
                    .set(EvalBaselineEntity::getPromotedAt, entity.getPromotedAt()));
        } else {
            mapper.insert(entity);
        }
    }
}
