package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ChatMessageEntity;
import com.airag.infrastructure.mapper.ChatMessageMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 聊天消息仓储。
 *
 * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §8.2</p>
 */
@Repository
public class ChatMessageRepository {

    private final ChatMessageMapper chatMessageMapper;

    public ChatMessageRepository(ChatMessageMapper chatMessageMapper) {
        this.chatMessageMapper = chatMessageMapper;
    }

    /**
     * 查询会话内所有消息，按 seq 升序。
     */
    public List<ChatMessageEntity> findBySessionId(String sessionId) {
        return chatMessageMapper.selectList(
            new LambdaQueryWrapper<ChatMessageEntity>()
                .eq(ChatMessageEntity::getSessionId, sessionId)
                .orderByAsc(ChatMessageEntity::getSeq));
    }

    /**
     * 查询会话内最近的 N 条消息，按 seq 升序（用于构建 Memory）。
     */
    public List<ChatMessageEntity> findRecentMessages(String sessionId, int limit) {
        List<ChatMessageEntity> all = chatMessageMapper.selectList(
            new LambdaQueryWrapper<ChatMessageEntity>()
                .eq(ChatMessageEntity::getSessionId, sessionId)
                .orderByDesc(ChatMessageEntity::getSeq)
                .last("LIMIT " + limit));
        // 反转回正序
        java.util.Collections.reverse(all);
        return all;
    }

    /**
     * 获取会话内最大 seq。
     */
    public int getMaxSeq(String sessionId) {
        List<ChatMessageEntity> list = chatMessageMapper.selectList(
            new LambdaQueryWrapper<ChatMessageEntity>()
                .eq(ChatMessageEntity::getSessionId, sessionId)
                .orderByDesc(ChatMessageEntity::getSeq)
                .last("LIMIT 1"));
        return list.isEmpty() ? 0 : (list.get(0).getSeq() == null ? 0 : list.get(0).getSeq());
    }

    /**
     * 新增消息。
     */
    public ChatMessageEntity insert(ChatMessageEntity entity) {
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(LocalDateTime.now());
        }
        chatMessageMapper.insert(entity);
        return entity;
    }

    /**
     * 更新消息内容（用于追加流式回答）。
     */
    public void updateContent(String messageId, String content) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setContent(content);
        chatMessageMapper.update(
            entity,
            new LambdaQueryWrapper<ChatMessageEntity>()
                .eq(ChatMessageEntity::getMessageId, messageId));
    }

    /**
     * 删除会话下所有消息。
     */
    public void deleteBySessionId(String sessionId) {
        chatMessageMapper.delete(
            new LambdaQueryWrapper<ChatMessageEntity>()
                .eq(ChatMessageEntity::getSessionId, sessionId));
    }
}
