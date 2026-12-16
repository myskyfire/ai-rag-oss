package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.FileAssetEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FileAssetMapper extends BaseMapper<FileAssetEntity> {
}