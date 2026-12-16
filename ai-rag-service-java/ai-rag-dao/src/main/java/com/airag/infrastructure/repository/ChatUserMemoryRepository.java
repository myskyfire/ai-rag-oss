package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.ChatUserMemoryEntity;
import com.airag.infrastructure.mapper.ChatUserMemoryMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 用户长期记忆仓储。
 *
 * <p>所有查询都带 user_id 条件，保证记忆作用域隔离。</p>
 */
@Repository
public class ChatUserMemoryRepository {

    private final ChatUserMemoryMapper mapper;

    public ChatUserMemoryRepository(ChatUserMemoryMapper mapper) {
        this.mapper = mapper;
    }

    /** 查询用户全部有效记忆，按更新时间倒序。 */
    public List<ChatUserMemoryEntity> findActiveByUserId(String userId) {
        return mapper.selectList(
            new LambdaQueryWrapper<ChatUserMemoryEntity>()
                .eq(ChatUserMemoryEntity::getUserId, userId)
                .eq(ChatUserMemoryEntity::getIsActive, 1)
                .orderByDesc(ChatUserMemoryEntity::getUpdatedAt));
    }

    /** 统计用户有效记忆数量。 */
    public long countActiveByUserId(String userId) {
        return mapper.selectCount(
            new LambdaQueryWrapper<ChatUserMemoryEntity>()
                .eq(ChatUserMemoryEntity::getUserId, userId)
                .eq(ChatUserMemoryEntity::getIsActive, 1));
    }

    /** 新增一条记忆。 */
    public ChatUserMemoryEntity insert(ChatUserMemoryEntity entity) {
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
        mapper.insert(entity);
        return entity;
    }

    /** 软删除单条记忆（校验 user_id 归属）。 */
    public int softDelete(String userId, String memoryId) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ChatUserMemoryEntity>()
                .eq(ChatUserMemoryEntity::getUserId, userId)
                .eq(ChatUserMemoryEntity::getMemoryId, memoryId)
                .eq(ChatUserMemoryEntity::getIsActive, 1)
                .set(ChatUserMemoryEntity::getIsActive, 0)
                .set(ChatUserMemoryEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /** 清空用户全部记忆（软删除）。 */
    public int softDeleteAll(String userId) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ChatUserMemoryEntity>()
                .eq(ChatUserMemoryEntity::getUserId, userId)
                .eq(ChatUserMemoryEntity::getIsActive, 1)
                .set(ChatUserMemoryEntity::getIsActive, 0)
                .set(ChatUserMemoryEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 超出上限时软删除最旧的记忆。
     *
     * @param keepCount 保留的最新记忆条数
     * @return 实际软删除条数
     */
    public int pruneToLimit(String userId, int keepCount) {
        List<ChatUserMemoryEntity> active = findActiveByUserId(userId);
        if (active.size() <= keepCount) {
            return 0;
        }
        int deleted = 0;
        for (int i = keepCount; i < active.size(); i++) {
            deleted += softDelete(userId, active.get(i).getMemoryId());
        }
        return deleted;
    }
}
