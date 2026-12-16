package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.ChatSessionEntity;
import com.airag.infrastructure.mapper.ChatSessionMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 聊天会话仓储。
 *
 * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §8.1</p>
 */
@Repository
public class ChatSessionRepository {

    private final ChatSessionMapper chatSessionMapper;

    public ChatSessionRepository(ChatSessionMapper chatSessionMapper) {
        this.chatSessionMapper = chatSessionMapper;
    }

    /**
     * 按 sessionId 查询会话。
     */
    public ChatSessionEntity findBySessionId(String sessionId) {
        return chatSessionMapper.selectOne(
            new LambdaQueryWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId));
    }

    /**
     * 按用户 ID 查询活跃会话，按更新时间倒序。
     */
    public List<ChatSessionEntity> findByUserId(Long userId) {
        return chatSessionMapper.selectList(
            new LambdaQueryWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getUserId, userId)
                .eq(ChatSessionEntity::getStatus, "active")
                .orderByDesc(ChatSessionEntity::getUpdatedAt));
    }

    /**
     * 创建会话，返回持久化后的 Entity（含自增 ID）。
     */
    public ChatSessionEntity insert(ChatSessionEntity entity) {
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(LocalDateTime.now());
        }
        if (entity.getUpdatedAt() == null) {
            entity.setUpdatedAt(LocalDateTime.now());
        }
        chatSessionMapper.insert(entity);
        return entity;
    }

    /**
     * 按 ID 更新会话字段。
     */
    public void updateById(ChatSessionEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        chatSessionMapper.updateById(entity);
    }

    /**
     * 更新会话标题。
     */
    public void updateTitle(String sessionId, String title) {
        chatSessionMapper.update(null,
            new LambdaUpdateWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId)
                .set(ChatSessionEntity::getTitle, title)
                .set(ChatSessionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 原子递增消息计数（SQL 层面 UPDATE SET message_count = message_count + 1）。
     */
    public void incrementMessageCount(String sessionId) {
        chatSessionMapper.update(null,
            new LambdaUpdateWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId)
                .setSql("message_count = message_count + 1")
                .set(ChatSessionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 归档会话。
     */
    public void archive(String sessionId) {
        chatSessionMapper.update(null,
            new LambdaUpdateWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId)
                .set(ChatSessionEntity::getStatus, "archived")
                .set(ChatSessionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 删除会话（物理删除）。
     */
    public void deleteBySessionId(String sessionId) {
        chatSessionMapper.delete(
            new LambdaQueryWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId));
    }
}
