package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.WebhookSubscriptionEntity;
import com.airag.infrastructure.mapper.WebhookSubscriptionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 出站 Webhook 订阅仓储。全局配置，管理员维护。 */
@Repository
public class WebhookSubscriptionRepository {

    private final WebhookSubscriptionMapper mapper;

    public WebhookSubscriptionRepository(WebhookSubscriptionMapper mapper) {
        this.mapper = mapper;
    }

    public List<WebhookSubscriptionEntity> findAll() {
        return mapper.selectList(new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .orderByAsc(WebhookSubscriptionEntity::getCreatedAt));
    }

    /**
     * 管理页按团队过滤：teamId == null 表示平台 admin 跨团队看全部；
     * 否则仅返回该团队的订阅（team_id 精确匹配）。
     */
    public List<WebhookSubscriptionEntity> findByTeam(Long teamId) {
        LambdaQueryWrapper<WebhookSubscriptionEntity> q = new LambdaQueryWrapper<WebhookSubscriptionEntity>();
        if (teamId != null) {
            q.eq(WebhookSubscriptionEntity::getTeamId, teamId);
        }
        return mapper.selectList(q.orderByAsc(WebhookSubscriptionEntity::getCreatedAt));
    }

    public List<WebhookSubscriptionEntity> findActive() {
        return mapper.selectList(new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .eq(WebhookSubscriptionEntity::getIsActive, 1)
                .orderByAsc(WebhookSubscriptionEntity::getCreatedAt));
    }

    public WebhookSubscriptionEntity findBySubscriptionId(String subscriptionId) {
        return mapper.selectOne(new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .eq(WebhookSubscriptionEntity::getSubscriptionId, subscriptionId)
                .last("LIMIT 1"));
    }

    /** 管理操作按团队校验归属：teamId == null 平台 admin 不限团队。 */
    public WebhookSubscriptionEntity findBySubscriptionIdAndTeam(String subscriptionId, Long teamId) {
        LambdaQueryWrapper<WebhookSubscriptionEntity> q = new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .eq(WebhookSubscriptionEntity::getSubscriptionId, subscriptionId);
        if (teamId != null) {
            q.eq(WebhookSubscriptionEntity::getTeamId, teamId);
        }
        return mapper.selectOne(q.last("LIMIT 1"));
    }

    public WebhookSubscriptionEntity insert(WebhookSubscriptionEntity entity) {
        LocalDateTime now = LocalDateTime.now();
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(now);
        }
        if (entity.getUpdatedAt() == null) {
            entity.setUpdatedAt(now);
        }
        if (entity.getIsActive() == null) {
            entity.setIsActive(1);
        }
        if (entity.getMaxAttempts() == null) {
            entity.setMaxAttempts(3);
        }
        if (entity.getLastStatus() == null) {
            entity.setLastStatus("unknown");
        }
        mapper.insert(entity);
        return entity;
    }

    public int update(WebhookSubscriptionEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        return mapper.updateById(entity);
    }

    /** 只更新投递状态字段，避免覆盖管理员正在编辑的配置。 */
    public int updateStatus(String subscriptionId, String status, String error, boolean delivered) {
        WebhookSubscriptionEntity patch = new WebhookSubscriptionEntity();
        patch.setLastStatus(status);
        patch.setLastError(error == null ? null : truncate(error, 512));
        if (delivered) {
            patch.setLastDeliveredAt(LocalDateTime.now());
        }
        return mapper.update(patch, new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .eq(WebhookSubscriptionEntity::getSubscriptionId, subscriptionId));
    }

    public int delete(String subscriptionId) {
        return mapper.delete(new LambdaQueryWrapper<WebhookSubscriptionEntity>()
                .eq(WebhookSubscriptionEntity::getSubscriptionId, subscriptionId));
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }
}
