package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.WebhookDeadLetterEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WebhookDeadLetterMapper extends BaseMapper<WebhookDeadLetterEntity> {
}
