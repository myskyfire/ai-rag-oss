package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.TeamStorageBackendEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 团队级 S3 存储后端 Mapper。 */
@Mapper
public interface TeamStorageBackendMapper extends BaseMapper<TeamStorageBackendEntity> {
}
