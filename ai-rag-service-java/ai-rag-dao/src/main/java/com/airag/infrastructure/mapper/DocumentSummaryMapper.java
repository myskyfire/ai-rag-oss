package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.DocumentSummaryEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DocumentSummaryMapper extends BaseMapper<DocumentSummaryEntity> {
}
