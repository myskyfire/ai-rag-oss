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

    /** 文档审批历史（resource_type=item）。 */
    public List<ReviewAuditEntity> findByItemId(Long itemId) {
        return findByResource(ReviewAuditEntity.RESOURCE_ITEM, itemId);
    }

    /** FAQ 审批历史（resource_type=faq）。 */
    public List<ReviewAuditEntity> findByFaqId(Long faqId) {
        return findByResource(ReviewAuditEntity.RESOURCE_FAQ, faqId);
    }

    /** 按实体类型 + 资源 ID 查询审批历史。 */
    public List<ReviewAuditEntity> findByResource(String resourceType, Long resourceId) {
        return mapper.selectList(new LambdaQueryWrapper<ReviewAuditEntity>()
            .eq(ReviewAuditEntity::getResourceType, resourceType)
            .eq(ReviewAuditEntity::getItemId, resourceId)
            .orderByDesc(ReviewAuditEntity::getCreatedAt));
    }
}
