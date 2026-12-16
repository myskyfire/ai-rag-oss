package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface RelationshipSourceMapper extends BaseMapper<RelationshipSourceEntity> {
}
