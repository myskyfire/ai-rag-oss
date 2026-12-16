package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.mapper.ReviewAuditMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 审批留痕数据访问层（P1-7）。 */
@Repository
public class ReviewAuditRepository {

    private final ReviewAuditMapper mapper;

    public ReviewAuditRepository(ReviewAuditMapper mapper) {
        this.mapper = mapper;
    }

    public void save(ReviewAuditEntity entity) {
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(LocalDateTime.now());
        }
        mapper.insert(entity);
    }

    public List<ReviewAuditEntity> findByItemId(Long itemId) {
        return mapper.selectList(new LambdaQueryWrapper<ReviewAuditEntity>()
            .eq(ReviewAuditEntity::getItemId, itemId)
            .orderByDesc(ReviewAuditEntity::getCreatedAt));
    }
}
