package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.AnswerReviewEntity;
import com.airag.infrastructure.mapper.AnswerReviewMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/** 答案审核队列数据访问层（P2-16）。 */
@Repository
public class AnswerReviewRepository {

    private final AnswerReviewMapper mapper;

    public AnswerReviewRepository(AnswerReviewMapper mapper) {
        this.mapper = mapper;
    }

    public AnswerReviewEntity save(AnswerReviewEntity entity) {
        if (entity.getCreatedAt() == null) entity.setCreatedAt(LocalDateTime.now());
        if (entity.getStatus() == null) entity.setStatus("pending");
        mapper.insert(entity);
        return entity;
    }

    public AnswerReviewEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public List<AnswerReviewEntity> queue(String status, int pageNo, int pageSize) {
        int offset = (pageNo - 1) * pageSize;
        LambdaQueryWrapper<AnswerReviewEntity> w = new LambdaQueryWrapper<AnswerReviewEntity>()
            .orderByDesc(AnswerReviewEntity::getCreatedAt)
            .last("LIMIT " + offset + "," + pageSize);
        if (status != null && !status.isBlank()) w.eq(AnswerReviewEntity::getStatus, status);
        return mapper.selectList(w);
    }

    public long count(String status) {
        LambdaQueryWrapper<AnswerReviewEntity> w = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) w.eq(AnswerReviewEntity::getStatus, status);
        return mapper.selectCount(w);
    }

    public void review(Long id, String status, Long reviewerId, String comment) {
        mapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AnswerReviewEntity>()
            .eq(AnswerReviewEntity::getId, id)
            .eq(AnswerReviewEntity::getStatus, "pending")
            .set(AnswerReviewEntity::getStatus, status)
            .set(AnswerReviewEntity::getReviewerId, reviewerId)
            .set(AnswerReviewEntity::getReviewComment, comment)
            .set(AnswerReviewEntity::getReviewedAt, LocalDateTime.now()));
    }
}
