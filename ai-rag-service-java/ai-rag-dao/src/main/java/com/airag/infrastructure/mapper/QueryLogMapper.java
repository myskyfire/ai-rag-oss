package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.QueryLogEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface QueryLogMapper extends BaseMapper<QueryLogEntity> {
}
