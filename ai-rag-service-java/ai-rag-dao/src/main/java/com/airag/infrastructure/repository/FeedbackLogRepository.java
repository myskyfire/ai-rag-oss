package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.FeedbackLogEntity;
import com.airag.infrastructure.mapper.FeedbackLogMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 反馈日志数据访问层。
 */
@Repository
public class FeedbackLogRepository {

    private final FeedbackLogMapper feedbackLogMapper;

    public FeedbackLogRepository(FeedbackLogMapper feedbackLogMapper) {
        this.feedbackLogMapper = feedbackLogMapper;
    }

    public void save(FeedbackLogEntity log) {
        if (log.getCreatedAt() == null) {
            log.setCreatedAt(LocalDateTime.now());
        }
        if (log.getTriageStatus() == null) {
            log.setTriageStatus("new");
        }
        feedbackLogMapper.insert(log);
    }

    public FeedbackLogEntity findById(Long id) {
        return feedbackLogMapper.selectById(id);
    }

    /**
     * 按去重键查询（同一用户 + queryLog 的 like/dislike 互斥更新用）。
     */
    public FeedbackLogEntity findByDedupeKey(String dedupeKey) {
        return feedbackLogMapper.selectOne(
            new LambdaQueryWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getDedupeKey, dedupeKey)
                .last("limit 1"));
    }

    public void updateTriage(Long id, String triageStatus, Long reviewerId, String triageReason,
                             String resolution, Long relatedItemId, String relatedItemVersion) {
        feedbackLogMapper.update(null,
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getId, id)
                .set(FeedbackLogEntity::getTriageStatus, triageStatus)
                .set(FeedbackLogEntity::getReviewerId, reviewerId)
                .set(FeedbackLogEntity::getTriageReason, triageReason)
                .set(FeedbackLogEntity::getResolution, resolution)
                .set(FeedbackLogEntity::getRelatedItemId, relatedItemId)
                .set(FeedbackLogEntity::getRelatedItemVersion, relatedItemVersion)
                .set(FeedbackLogEntity::getReviewedAt, LocalDateTime.now())
                .set(FeedbackLogEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public void bindEvalCase(Long id, Long evalDatasetId, Long evalCaseId) {
        feedbackLogMapper.update(null,
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getId, id)
                .set(FeedbackLogEntity::getTriageStatus, "converted")
                .set(FeedbackLogEntity::getEvalDatasetId, evalDatasetId)
                .set(FeedbackLogEntity::getEvalCaseId, evalCaseId)
                .set(FeedbackLogEntity::getReviewedAt, LocalDateTime.now())
                .set(FeedbackLogEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 分页查询 triage 队列（按状态/分类/知识库过滤）。
     */
    public java.util.List<FeedbackLogEntity> findTriageQueue(String triageStatus, String category,
                                                             int pageNo, int pageSize) {
        int offset = (pageNo - 1) * pageSize;
        LambdaQueryWrapper<FeedbackLogEntity> wrapper = new LambdaQueryWrapper<FeedbackLogEntity>()
                .orderByDesc(FeedbackLogEntity::getCreatedAt)
                .last("LIMIT " + offset + "," + pageSize);
        if (triageStatus != null && !triageStatus.isBlank()) {
            wrapper.eq(FeedbackLogEntity::getTriageStatus, triageStatus);
        }
        if (category != null && !category.isBlank()) {
            wrapper.eq(FeedbackLogEntity::getCategory, category);
        }
        return feedbackLogMapper.selectList(wrapper);
    }

    /**
     * 统计 triage 队列总数，过滤条件与 {@link #findTriageQueue} 保持一致。
     */
    public long countTriageQueue(String triageStatus, String category) {
        LambdaQueryWrapper<FeedbackLogEntity> wrapper = new LambdaQueryWrapper<>();
        if (triageStatus != null && !triageStatus.isBlank()) {
            wrapper.eq(FeedbackLogEntity::getTriageStatus, triageStatus);
        }
        if (category != null && !category.isBlank()) {
            wrapper.eq(FeedbackLogEntity::getCategory, category);
        }
        return feedbackLogMapper.selectCount(wrapper);
    }

    /**
     * 按查询日志ID查询反馈列表。
     */
    public List<FeedbackLogEntity> findByQueryLogId(Long queryLogId) {
        return feedbackLogMapper.selectList(
            new LambdaQueryWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getQueryLogId, queryLogId)
                .orderByDesc(FeedbackLogEntity::getCreatedAt)
        );
    }

    /**
     * 按用户ID分页查询反馈。
     */
    public List<FeedbackLogEntity> findByUserId(Long userId, int pageNo, int pageSize) {
        int offset = (pageNo - 1) * pageSize;
        return feedbackLogMapper.selectList(
            new LambdaQueryWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getUserId, userId)
                .orderByDesc(FeedbackLogEntity::getCreatedAt)
                .last("LIMIT " + offset + "," + pageSize)
        );
    }

    /**
     * 按用户ID统计反馈总数。
     */
    public long countByUserId(Long userId) {
        return feedbackLogMapper.selectCount(
            new LambdaQueryWrapper<FeedbackLogEntity>()
                .eq(FeedbackLogEntity::getUserId, userId)
        );
    }

    /**
     * 按知识库ID查询反馈（通过 query_log 关联，简化为全部查询）。
     */
    public List<FeedbackLogEntity> findAll(int pageNo, int pageSize) {
        int offset = (pageNo - 1) * pageSize;
        return feedbackLogMapper.selectList(
            new LambdaQueryWrapper<FeedbackLogEntity>()
                .orderByDesc(FeedbackLogEntity::getCreatedAt)
                .last("LIMIT " + offset + "," + pageSize)
        );
    }

    /**
     * 统计反馈总数。
     */
    public long countAll() {
        return feedbackLogMapper.selectCount(null);
    }
}
