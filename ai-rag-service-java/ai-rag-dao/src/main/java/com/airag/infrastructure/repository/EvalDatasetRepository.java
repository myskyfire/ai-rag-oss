package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.mapper.EvalDatasetMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 评测数据集数据访问层。
 */
@Repository
public class EvalDatasetRepository {

    private final EvalDatasetMapper evalDatasetMapper;

    public EvalDatasetRepository(EvalDatasetMapper evalDatasetMapper) {
        this.evalDatasetMapper = evalDatasetMapper;
    }

    public EvalDatasetEntity findById(Long id) {
        return evalDatasetMapper.selectById(id);
    }

    public List<EvalDatasetEntity> findByKbId(Long kbId) {
        return evalDatasetMapper.selectList(
            new LambdaQueryWrapper<EvalDatasetEntity>()
                .eq(EvalDatasetEntity::getKbId, kbId)
                .orderByDesc(EvalDatasetEntity::getCreatedAt));
    }

    public Page<EvalDatasetEntity> selectPage(int pageNo, int pageSize) {
        return evalDatasetMapper.selectPage(new Page<>(pageNo, pageSize),
            new LambdaQueryWrapper<EvalDatasetEntity>()
                .orderByDesc(EvalDatasetEntity::getCreatedAt));
    }

    public void insert(EvalDatasetEntity entity) {
        evalDatasetMapper.insert(entity);
    }

    public void updateById(EvalDatasetEntity entity) {
        evalDatasetMapper.updateById(entity);
    }

    public void deleteById(Long id) {
        evalDatasetMapper.deleteById(id);
    }

    public void incrementCaseCount(Long datasetId, int delta) {
        EvalDatasetEntity entity = findById(datasetId);
        if (entity != null) {
            entity.setCaseCount((entity.getCaseCount() != null ? entity.getCaseCount() : 0) + delta);
            evalDatasetMapper.updateById(entity);
        }
    }
}
