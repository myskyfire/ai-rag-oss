package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface KnowledgeItemMapper extends BaseMapper<KnowledgeItemEntity> {
}