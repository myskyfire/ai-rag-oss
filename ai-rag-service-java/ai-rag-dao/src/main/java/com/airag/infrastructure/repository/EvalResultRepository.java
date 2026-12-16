package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.EvalResultEntity;
import com.airag.infrastructure.mapper.EvalResultMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 评测结果数据访问层。
 */
@Repository
public class EvalResultRepository {

    private final EvalResultMapper evalResultMapper;

    public EvalResultRepository(EvalResultMapper evalResultMapper) {
        this.evalResultMapper = evalResultMapper;
    }

    public EvalResultEntity findById(Long id) {
        return evalResultMapper.selectById(id);
    }

    public List<EvalResultEntity> findByTaskId(Long taskId) {
        return evalResultMapper.selectList(
            new LambdaQueryWrapper<EvalResultEntity>()
                .eq(EvalResultEntity::getTaskId, taskId)
                .orderByAsc(EvalResultEntity::getId));
    }

    public long countByTaskId(Long taskId) {
        return evalResultMapper.selectCount(
            new LambdaQueryWrapper<EvalResultEntity>()
                .eq(EvalResultEntity::getTaskId, taskId));
    }

    public void insert(EvalResultEntity entity) {
        evalResultMapper.insert(entity);
    }

    public void batchInsert(List<EvalResultEntity> entities) {
        for (EvalResultEntity entity : entities) {
            evalResultMapper.insert(entity);
        }
    }

    public void deleteByTaskId(Long taskId) {
        evalResultMapper.delete(
            new LambdaQueryWrapper<EvalResultEntity>()
                .eq(EvalResultEntity::getTaskId, taskId));
    }
}
