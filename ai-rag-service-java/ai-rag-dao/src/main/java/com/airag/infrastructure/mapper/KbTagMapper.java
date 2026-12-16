package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.KbTagEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 知识库标签字典 Mapper。 */
@Mapper
public interface KbTagMapper extends BaseMapper<KbTagEntity> {
}
