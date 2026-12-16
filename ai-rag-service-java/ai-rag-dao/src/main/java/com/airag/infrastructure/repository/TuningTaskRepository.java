package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.TuningTaskEntity;
import com.airag.infrastructure.mapper.TuningTaskMapper;
import org.springframework.stereotype.Repository;

/**
 * 参数微调实验任务数据访问层。
 */
@Repository
public class TuningTaskRepository {

    private final TuningTaskMapper tuningTaskMapper;

    public TuningTaskRepository(TuningTaskMapper tuningTaskMapper) {
        this.tuningTaskMapper = tuningTaskMapper;
    }

    public TuningTaskEntity findById(Long id) {
        return tuningTaskMapper.selectById(id);
    }

    public TuningTaskEntity findByTaskCode(String taskCode) {
        return tuningTaskMapper.selectOne(
            new LambdaQueryWrapper<TuningTaskEntity>()
                .eq(TuningTaskEntity::getTaskCode, taskCode)
                .last("limit 1"));
    }

    public Page<TuningTaskEntity> selectPage(int pageNo, int pageSize) {
        return tuningTaskMapper.selectPage(new Page<>(pageNo, pageSize),
            new LambdaQueryWrapper<TuningTaskEntity>()
                .orderByDesc(TuningTaskEntity::getCreatedAt));
    }

    public void insert(TuningTaskEntity entity) {
        tuningTaskMapper.insert(entity);
    }

    public void updateById(TuningTaskEntity entity) {
        tuningTaskMapper.updateById(entity);
    }
}
