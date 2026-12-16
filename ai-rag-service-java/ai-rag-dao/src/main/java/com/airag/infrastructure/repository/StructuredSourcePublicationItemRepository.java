package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.StructuredSourcePublicationItemEntity;
import com.airag.infrastructure.mapper.StructuredSourcePublicationItemMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class StructuredSourcePublicationItemRepository {

    private final StructuredSourcePublicationItemMapper mapper;

    public StructuredSourcePublicationItemRepository(StructuredSourcePublicationItemMapper mapper) {
        this.mapper = mapper;
    }

    public void insert(StructuredSourcePublicationItemEntity entity) {
        mapper.insert(entity);
    }

    public List<StructuredSourcePublicationItemEntity> findByPublicationId(Long publicationId) {
        return mapper.selectList(new LambdaQueryWrapper<StructuredSourcePublicationItemEntity>()
                .eq(StructuredSourcePublicationItemEntity::getPublicationId, publicationId)
                .orderByAsc(StructuredSourcePublicationItemEntity::getId));
    }

    public List<StructuredSourcePublicationItemEntity> findByTaskCode(String taskCode) {
        return mapper.selectList(new LambdaQueryWrapper<StructuredSourcePublicationItemEntity>()
                .eq(StructuredSourcePublicationItemEntity::getTaskCode, taskCode));
    }

    public void updateTaskStatus(String taskCode, String taskStatus, String bodyStatus) {
        StructuredSourcePublicationItemEntity update = new StructuredSourcePublicationItemEntity();
        update.setTaskStatus(taskStatus);
        update.setBodyStatus(bodyStatus);
        update.setUpdatedAt(LocalDateTime.now());
        mapper.update(update, new LambdaUpdateWrapper<StructuredSourcePublicationItemEntity>()
                .eq(StructuredSourcePublicationItemEntity::getTaskCode, taskCode));
    }
}
