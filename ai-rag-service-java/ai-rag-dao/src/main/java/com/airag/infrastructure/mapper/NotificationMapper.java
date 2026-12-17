package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.NotificationEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 站内通知 Mapper。 */
@Mapper
public interface NotificationMapper extends BaseMapper<NotificationEntity> {
}
