package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.EvalCaseEntity;
import com.airag.infrastructure.mapper.EvalCaseMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 评测用例数据访问层。
 */
@Repository
public class EvalCaseRepository {

    private final EvalCaseMapper evalCaseMapper;

    public EvalCaseRepository(EvalCaseMapper evalCaseMapper) {
        this.evalCaseMapper = evalCaseMapper;
    }

    public EvalCaseEntity findById(Long id) {
        return evalCaseMapper.selectById(id);
    }

    public List<EvalCaseEntity> findByDatasetId(Long datasetId) {
        return evalCaseMapper.selectList(
            new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, datasetId)
                .orderByAsc(EvalCaseEntity::getSortOrder));
    }

    public long countByDatasetId(Long datasetId) {
        return evalCaseMapper.selectCount(
            new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, datasetId));
    }

    public void insert(EvalCaseEntity entity) {
        evalCaseMapper.insert(entity);
    }

    public void batchInsert(List<EvalCaseEntity> entities) {
        for (EvalCaseEntity entity : entities) {
            evalCaseMapper.insert(entity);
        }
    }

    public void updateById(EvalCaseEntity entity) {
        evalCaseMapper.updateById(entity);
    }

    public void deleteById(Long id) {
        evalCaseMapper.deleteById(id);
    }

    public void deleteByDatasetId(Long datasetId) {
        evalCaseMapper.delete(
            new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, datasetId));
    }
}
