package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.EvalTaskEntity;
import com.airag.infrastructure.mapper.EvalTaskMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 评测任务数据访问层。
 */
@Repository
public class EvalTaskRepository {

    private final EvalTaskMapper evalTaskMapper;

    public EvalTaskRepository(EvalTaskMapper evalTaskMapper) {
        this.evalTaskMapper = evalTaskMapper;
    }

    public EvalTaskEntity findById(Long id) {
        return evalTaskMapper.selectById(id);
    }

    public EvalTaskEntity findByTaskCode(String taskCode) {
        return evalTaskMapper.selectOne(
            new LambdaQueryWrapper<EvalTaskEntity>()
                .eq(EvalTaskEntity::getTaskCode, taskCode)
                .last("limit 1"));
    }

    public Page<EvalTaskEntity> selectPage(int pageNo, int pageSize) {
        return evalTaskMapper.selectPage(new Page<>(pageNo, pageSize),
            new LambdaQueryWrapper<EvalTaskEntity>()
                .orderByDesc(EvalTaskEntity::getCreatedAt));
    }

    public List<EvalTaskEntity> findByDatasetId(Long datasetId) {
        return evalTaskMapper.selectList(
            new LambdaQueryWrapper<EvalTaskEntity>()
                .eq(EvalTaskEntity::getDatasetId, datasetId)
                .orderByDesc(EvalTaskEntity::getCreatedAt));
    }

    public void insert(EvalTaskEntity entity) {
        evalTaskMapper.insert(entity);
    }

    public void updateById(EvalTaskEntity entity) {
        evalTaskMapper.updateById(entity);
    }

    public void updateStatus(String taskCode, String taskStatus, LocalDateTime startedAt, LocalDateTime finishedAt, String errorMessage) {
        LambdaUpdateWrapper<EvalTaskEntity> wrapper = new LambdaUpdateWrapper<EvalTaskEntity>()
            .eq(EvalTaskEntity::getTaskCode, taskCode)
            .set(EvalTaskEntity::getTaskStatus, taskStatus);
        if (startedAt != null) {
            wrapper.set(EvalTaskEntity::getStartedAt, startedAt);
        }
        if (finishedAt != null) {
            wrapper.set(EvalTaskEntity::getFinishedAt, finishedAt);
        }
        if (errorMessage != null) {
            wrapper.set(EvalTaskEntity::getErrorMessage, errorMessage);
        }
        evalTaskMapper.update(null, wrapper);
    }

    public void incrementCompletedCases(String taskCode) {
        EvalTaskEntity entity = findByTaskCode(taskCode);
        if (entity != null) {
            entity.setCompletedCases((entity.getCompletedCases() != null ? entity.getCompletedCases() : 0) + 1);
            evalTaskMapper.updateById(entity);
        }
    }

    public void updateMetricSummary(String taskCode, String metricSummary) {
        evalTaskMapper.update(null,
            new LambdaUpdateWrapper<EvalTaskEntity>()
                .eq(EvalTaskEntity::getTaskCode, taskCode)
                .set(EvalTaskEntity::getMetricSummary, metricSummary));
    }

    public void updateGateResult(String taskCode, String gateStatus, String gateReportJson) {
        evalTaskMapper.update(null,
            new LambdaUpdateWrapper<EvalTaskEntity>()
                .eq(EvalTaskEntity::getTaskCode, taskCode)
                .set(EvalTaskEntity::getGateStatus, gateStatus)
                .set(EvalTaskEntity::getGateReportJson, gateReportJson));
    }
}
