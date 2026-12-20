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
     * 首句占位：仅当标题仍为默认值（空 / 新对话 / 新会话）时才写入。
     *
     * <p>若用户在发首条消息前已手动改名，本方法返回 0 行，自动标题流程整体跳过，
     * 保证用户意图优先。</p>
     *
     * @return 影响行数（1=写入占位成功，0=用户已改名）
     */
    public int updateTitleIfUntouched(String sessionId, String newTitle) {
        return chatSessionMapper.update(null,
            new LambdaUpdateWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId)
                .and(w -> w.isNull(ChatSessionEntity::getTitle)
                    .or().eq(ChatSessionEntity::getTitle, "")
                    .or().eq(ChatSessionEntity::getTitle, "新对话")
                    .or().eq(ChatSessionEntity::getTitle, "新会话"))
                .set(ChatSessionEntity::getTitle, newTitle)
                .set(ChatSessionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * CAS 更新标题：仅当当前标题等于 expectedTitle 时才写入 newTitle。
     *
     * <p>用于会话自动标题：首句占位 -> LLM 改写两步之间，若用户手动改了名，
     * 当前标题已不等于占位值，本方法返回 0 行，从而保证"用户改名永不被自动覆盖"。</p>
     *
     * @return 影响行数（1=更新成功，0=期间被改过）
     */
    public int updateTitleIfCurrent(String sessionId, String expectedTitle, String newTitle) {
        return chatSessionMapper.update(null,
            new LambdaUpdateWrapper<ChatSessionEntity>()
                .eq(ChatSessionEntity::getSessionId, sessionId)
                .eq(ChatSessionEntity::getTitle, expectedTitle)
                .set(ChatSessionEntity::getTitle, newTitle)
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
