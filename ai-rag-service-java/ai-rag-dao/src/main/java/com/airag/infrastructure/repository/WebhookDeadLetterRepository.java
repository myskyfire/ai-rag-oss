package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.WebhookDeadLetterEntity;
import com.airag.infrastructure.mapper.WebhookDeadLetterMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Webhook 投递死信仓储。 */
@Repository
public class WebhookDeadLetterRepository {

    private final WebhookDeadLetterMapper mapper;

    public WebhookDeadLetterRepository(WebhookDeadLetterMapper mapper) {
        this.mapper = mapper;
    }

    /** 写死信：以 (subscriptionId, eventId) 幂等，重复投递失败不重复记录。 */
    public boolean recordIfAbsent(WebhookDeadLetterEntity entity) {
        Long count = mapper.selectCount(new LambdaQueryWrapper<WebhookDeadLetterEntity>()
                .eq(WebhookDeadLetterEntity::getSubscriptionId, entity.getSubscriptionId())
                .eq(WebhookDeadLetterEntity::getEventId, entity.getEventId()));
        if (count != null && count > 0) {
            return false;
        }
        if (entity.getDeadLetterId() == null) {
            entity.setDeadLetterId(UUID.randomUUID().toString());
        }
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(LocalDateTime.now());
        }
        if (entity.getReplayed() == null) {
            entity.setReplayed(0);
        }
        mapper.insert(entity);
        return true;
    }

    public List<WebhookDeadLetterEntity> findRecent(int limit) {
        return mapper.selectList(new LambdaQueryWrapper<WebhookDeadLetterEntity>()
                .orderByDesc(WebhookDeadLetterEntity::getCreatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    /** 管理页按团队过滤死信：teamId == null 平台 admin 看全部。 */
    public List<WebhookDeadLetterEntity> findRecentByTeam(int limit, Long teamId) {
        LambdaQueryWrapper<WebhookDeadLetterEntity> q = new LambdaQueryWrapper<WebhookDeadLetterEntity>();
        if (teamId != null) {
            q.eq(WebhookDeadLetterEntity::getTeamId, teamId);
        }
        return mapper.selectList(q.orderByDesc(WebhookDeadLetterEntity::getCreatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }
}
