package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.WebSearchProviderEntity;
import com.airag.infrastructure.mapper.WebSearchProviderMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 联网搜索 Provider 仓储，按 user_id 隔离。 */
@Repository
public class WebSearchProviderRepository {

    private final WebSearchProviderMapper mapper;

    public WebSearchProviderRepository(WebSearchProviderMapper mapper) {
        this.mapper = mapper;
    }

    public List<WebSearchProviderEntity> findByUserId(String userId) {
        return mapper.selectList(new LambdaQueryWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .orderByDesc(WebSearchProviderEntity::getIsDefault)
            .orderByDesc(WebSearchProviderEntity::getCreatedAt));
    }

    public WebSearchProviderEntity findByProviderId(String userId, String providerId) {
        return mapper.selectOne(new LambdaQueryWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .eq(WebSearchProviderEntity::getProviderId, providerId)
            .last("LIMIT 1"));
    }

    /** 取用户默认启用的实例；没有默认则取任一启用的实例。 */
    public WebSearchProviderEntity findDefault(String userId) {
        WebSearchProviderEntity def = mapper.selectOne(new LambdaQueryWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .eq(WebSearchProviderEntity::getIsActive, 1)
            .eq(WebSearchProviderEntity::getIsDefault, 1)
            .last("LIMIT 1"));
        if (def != null) {
            return def;
        }
        return mapper.selectOne(new LambdaQueryWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .eq(WebSearchProviderEntity::getIsActive, 1)
            .last("LIMIT 1"));
    }

    public WebSearchProviderEntity insert(WebSearchProviderEntity entity) {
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
        if (entity.getMaxResults() == null) {
            entity.setMaxResults(5);
        }
        mapper.insert(entity);
        return entity;
    }

    public int update(WebSearchProviderEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        return mapper.updateById(entity);
    }

    public int delete(String userId, String providerId) {
        return mapper.delete(new LambdaQueryWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .eq(WebSearchProviderEntity::getProviderId, providerId));
    }

    /** 清除该用户其他实例的默认标记，供 setDefault 使用。 */
    public int clearDefault(String userId) {
        return mapper.update(null, new LambdaUpdateWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .set(WebSearchProviderEntity::getIsDefault, 0)
            .set(WebSearchProviderEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /** 将指定实例设为默认（调用方先 clearDefault）。 */
    public int setDefault(String userId, String providerId) {
        return mapper.update(null, new LambdaUpdateWrapper<WebSearchProviderEntity>()
            .eq(WebSearchProviderEntity::getUserId, userId)
            .eq(WebSearchProviderEntity::getProviderId, providerId)
            .set(WebSearchProviderEntity::getIsDefault, 1)
            .set(WebSearchProviderEntity::getUpdatedAt, LocalDateTime.now()));
    }
}
