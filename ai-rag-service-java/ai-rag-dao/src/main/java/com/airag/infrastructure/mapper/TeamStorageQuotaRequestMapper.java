package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.TeamStorageQuotaRequestEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 团队存储额度扩容申请单 Mapper。 */
@Mapper
public interface TeamStorageQuotaRequestMapper extends BaseMapper<TeamStorageQuotaRequestEntity> {
}
