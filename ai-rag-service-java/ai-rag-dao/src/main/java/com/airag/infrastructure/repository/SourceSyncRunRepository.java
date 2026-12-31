package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.mapper.SourceSyncRunMapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

@Repository
public class SourceSyncRunRepository {

    private final SourceSyncRunMapper mapper;

    public SourceSyncRunRepository(SourceSyncRunMapper mapper) {
        this.mapper = mapper;
    }

    public void insert(SourceSyncRunEntity entity) {
        mapper.insert(entity);
    }

    public void bindTaskCode(Long runId, String taskCode) {
        SourceSyncRunEntity entity = new SourceSyncRunEntity();
        entity.setId(runId);
        entity.setTaskCode(taskCode);
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(entity);
    }

    public void update(SourceSyncRunEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(entity);
    }

    public SourceSyncRunEntity findByTaskCode(String taskCode) {
        return mapper.selectOne(new LambdaQueryWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getTaskCode, taskCode).last("limit 1"));
    }

    /** Q2：按批幂等键查首次受理的 run。 */
    public SourceSyncRunEntity findByIdempotencyKey(Long dataSourceId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getDataSourceId, dataSourceId)
                .eq(SourceSyncRunEntity::getIdempotencyKey, idempotencyKey)
                .last("limit 1"));
    }

    public SourceSyncRunEntity findByIdAndDataSourceId(Long runId, Long dataSourceId) {
        return mapper.selectOne(new LambdaQueryWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getId, runId)
                .eq(SourceSyncRunEntity::getDataSourceId, dataSourceId)
                .last("limit 1"));
    }

    public int markProcessing(String taskCode, LocalDateTime startedAt) {
        return mapper.update(null, new LambdaUpdateWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getTaskCode, taskCode)
                .eq(SourceSyncRunEntity::getStatus, "accepted")
                .set(SourceSyncRunEntity::getStatus, "processing")
                .set(SourceSyncRunEntity::getPhase, "starting")
                .set(SourceSyncRunEntity::getProgressPercent, 0)
                .set(SourceSyncRunEntity::getStartedAt, startedAt)
                .set(SourceSyncRunEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public int recordProgress(String taskCode, String phase, int progressPercent, int totalItems,
                              LocalDateTime startedAt) {
        return mapper.update(null, new LambdaUpdateWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getTaskCode, taskCode)
                .in(SourceSyncRunEntity::getStatus, "accepted", "processing")
                .and(wrapper -> wrapper.isNull(SourceSyncRunEntity::getProgressPercent)
                        .or().le(SourceSyncRunEntity::getProgressPercent, progressPercent))
                .set(SourceSyncRunEntity::getStatus, "processing")
                .set(SourceSyncRunEntity::getPhase, phase)
                .set(SourceSyncRunEntity::getProgressPercent, progressPercent)
                .set(SourceSyncRunEntity::getTotalItems, totalItems)
                .set(SourceSyncRunEntity::getStartedAt, startedAt)
                .set(SourceSyncRunEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public int complete(String taskCode, SourceSyncRunEntity summary, LocalDateTime finishedAt) {
        return mapper.update(null, new LambdaUpdateWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getTaskCode, taskCode)
                .in(SourceSyncRunEntity::getStatus, "accepted", "processing")
                .set(SourceSyncRunEntity::getStatus, "completed")
                .set(SourceSyncRunEntity::getPhase, "completed")
                .set(SourceSyncRunEntity::getProgressPercent, 100)
                .set(SourceSyncRunEntity::getTotalItems, summary.getTotalItems())
                .set(SourceSyncRunEntity::getSyncedCount, summary.getSyncedCount())
                .set(SourceSyncRunEntity::getCreatedCount, summary.getCreatedCount())
                .set(SourceSyncRunEntity::getUpdatedCount, summary.getUpdatedCount())
                .set(SourceSyncRunEntity::getUnchangedCount, summary.getUnchangedCount())
                .set(SourceSyncRunEntity::getDeletedCount, summary.getDeletedCount())
                .set(SourceSyncRunEntity::getFailedCount, summary.getFailedCount())
                .set(SourceSyncRunEntity::getFollowupTaskCount, summary.getFollowupTaskCount())
                .set(SourceSyncRunEntity::getErrorCode, null)
                .set(SourceSyncRunEntity::getErrorSummary, null)
                .set(SourceSyncRunEntity::getResultSummaryJson, summary.getResultSummaryJson())
                .set(SourceSyncRunEntity::getFinishedAt, finishedAt)
                .set(SourceSyncRunEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public int fail(String taskCode, String errorCode, String errorSummary, String resultSummaryJson,
                    LocalDateTime finishedAt) {
        return mapper.update(null, new LambdaUpdateWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getTaskCode, taskCode)
                .in(SourceSyncRunEntity::getStatus, "accepted", "processing")
                .set(SourceSyncRunEntity::getStatus, "failed")
                .set(SourceSyncRunEntity::getPhase, "failed")
                .set(SourceSyncRunEntity::getErrorCode, errorCode)
                .set(SourceSyncRunEntity::getErrorSummary, errorSummary)
                .set(SourceSyncRunEntity::getResultSummaryJson, resultSummaryJson)
                .set(SourceSyncRunEntity::getFinishedAt, finishedAt)
                .set(SourceSyncRunEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /** 查询指定数据源最近一次同步批次，供定时调度判断到期与防重叠。 */
    public SourceSyncRunEntity findLatestByDataSourceId(Long dataSourceId) {
        return mapper.selectOne(new LambdaQueryWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getDataSourceId, dataSourceId)
                .orderByDesc(SourceSyncRunEntity::getId)
                .last("limit 1"));
    }

    public Page<SourceSyncRunEntity> selectPage(Long dataSourceId, int pageNo, int pageSize) {
        return mapper.selectPage(new Page<>(pageNo, pageSize), new LambdaQueryWrapper<SourceSyncRunEntity>()
                .eq(SourceSyncRunEntity::getDataSourceId, dataSourceId)
                .orderByDesc(SourceSyncRunEntity::getId));
    }
}
