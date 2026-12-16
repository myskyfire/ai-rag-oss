package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.IndexOutboxEventEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IndexOutboxEventMapper extends BaseMapper<IndexOutboxEventEntity> {
}
