package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SourceSyncRunMapper extends BaseMapper<SourceSyncRunEntity> {
}
