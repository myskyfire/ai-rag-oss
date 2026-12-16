package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import com.airag.infrastructure.mapper.RelationshipSourceMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 声明式关系来源登记访问层。
 */
@Repository
public class RelationshipSourceRepository {

    private final RelationshipSourceMapper relationshipSourceMapper;

    public RelationshipSourceRepository(RelationshipSourceMapper relationshipSourceMapper) {
        this.relationshipSourceMapper = relationshipSourceMapper;
    }

    public RelationshipSourceEntity findByScope(Long kbId, String sourceNamespace, String sourceRef) {
        return relationshipSourceMapper.selectOne(new LambdaQueryWrapper<RelationshipSourceEntity>()
                .eq(RelationshipSourceEntity::getKbId, kbId)
                .eq(RelationshipSourceEntity::getSourceNamespace, sourceNamespace)
                .eq(RelationshipSourceEntity::getSourceRef, sourceRef)
                .last("limit 1"));
    }

    public RelationshipSourceEntity findById(Long id) {
        return relationshipSourceMapper.selectById(id);
    }

    public List<RelationshipSourceEntity> findByKbId(Long kbId, String sourceNamespace) {
        LambdaQueryWrapper<RelationshipSourceEntity> wrapper = new LambdaQueryWrapper<RelationshipSourceEntity>()
                .eq(RelationshipSourceEntity::getKbId, kbId)
                .orderByDesc(RelationshipSourceEntity::getUpdatedAt)
                .orderByDesc(RelationshipSourceEntity::getId);
        if (sourceNamespace != null && !sourceNamespace.isBlank()) {
            wrapper.eq(RelationshipSourceEntity::getSourceNamespace, sourceNamespace);
        }
        return relationshipSourceMapper.selectList(wrapper);
    }

    public void insert(RelationshipSourceEntity entity) {
        relationshipSourceMapper.insert(entity);
    }

    public void update(RelationshipSourceEntity entity) {
        relationshipSourceMapper.updateById(entity);
    }
}
