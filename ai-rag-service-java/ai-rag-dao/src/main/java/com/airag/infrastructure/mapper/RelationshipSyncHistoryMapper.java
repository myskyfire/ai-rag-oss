package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.RelationshipSyncHistoryEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface RelationshipSyncHistoryMapper extends BaseMapper<RelationshipSyncHistoryEntity> {
}
