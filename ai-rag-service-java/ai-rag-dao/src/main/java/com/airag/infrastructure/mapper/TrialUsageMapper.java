package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.TrialUsageEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 平台试用 token 用量 Mapper。 */
@Mapper
public interface TrialUsageMapper extends BaseMapper<TrialUsageEntity> {
}
