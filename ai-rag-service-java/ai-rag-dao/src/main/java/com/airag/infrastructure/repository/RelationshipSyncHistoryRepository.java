package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.RelationshipSyncHistoryEntity;
import com.airag.infrastructure.mapper.RelationshipSyncHistoryMapper;
import org.springframework.stereotype.Repository;

/**
 * 声明式关系同步历史访问层。
 */
@Repository
public class RelationshipSyncHistoryRepository {

    private final RelationshipSyncHistoryMapper relationshipSyncHistoryMapper;

    public RelationshipSyncHistoryRepository(RelationshipSyncHistoryMapper relationshipSyncHistoryMapper) {
        this.relationshipSyncHistoryMapper = relationshipSyncHistoryMapper;
    }

    public Page<RelationshipSyncHistoryEntity> selectPage(
            Long kbId, String sourceNamespace, int pageNo, int pageSize) {
        LambdaQueryWrapper<RelationshipSyncHistoryEntity> wrapper = new LambdaQueryWrapper<RelationshipSyncHistoryEntity>()
                .eq(RelationshipSyncHistoryEntity::getKbId, kbId)
                .orderByDesc(RelationshipSyncHistoryEntity::getCreatedAt)
                .orderByDesc(RelationshipSyncHistoryEntity::getId);
        if (sourceNamespace != null && !sourceNamespace.isBlank()) {
            wrapper.eq(RelationshipSyncHistoryEntity::getSourceNamespace, sourceNamespace);
        }
        return relationshipSyncHistoryMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
    }

    public void insert(RelationshipSyncHistoryEntity entity) {
        relationshipSyncHistoryMapper.insert(entity);
    }
}
