package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.WebhookSubscriptionEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WebhookSubscriptionMapper extends BaseMapper<WebhookSubscriptionEntity> {
}
