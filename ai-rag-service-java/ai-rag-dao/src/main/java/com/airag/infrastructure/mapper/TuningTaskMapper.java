package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.TuningTaskEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TuningTaskMapper extends BaseMapper<TuningTaskEntity> {
}
