package com.airag.application.search;

import com.airag.infrastructure.entity.ChatMessageEntity;
import com.airag.infrastructure.entity.ChatSessionEntity;
import com.airag.infrastructure.repository.ChatMessageRepository;
import com.airag.infrastructure.repository.ChatSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AskConversationServiceTest {

    private ChatSessionRepository sessionRepository;
    private ChatMessageRepository messageRepository;
    private AskConversationService service;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(ChatSessionRepository.class);
        messageRepository = mock(ChatMessageRepository.class);
        service = new AskConversationService(sessionRepository, messageRepository);
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "maxHistory", 10);
    }

    private ChatSessionEntity session(String sessionId, Long userId, String status) {
        ChatSessionEntity s = new ChatSessionEntity();
        s.setSessionId(sessionId);
        s.setUserId(userId);
        s.setStatus(status);
        s.setScopeSearchType("kb_qa");
        return s;
    }

    private ChatMessageEntity message(String role, String content) {
        ChatMessageEntity m = new ChatMessageEntity();
        m.setRole(role);
        m.setContent(content);
        return m;
    }

    @Test
    @DisplayName("关闭时不加载、不写入")
    void disabledNoop() {
        ReflectionTestUtils.setField(service, "enabled", false);
        assertEquals("", service.loadHistory("c1", 1L));
        service.append("c1", 1L, "q", "a");
        verifyNoInteractions(sessionRepository, messageRepository);
    }

    @Test
    @DisplayName("首轮（会话不存在）返回空历史")
    void firstTurnEmptyHistory() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(null);
        assertEquals("", service.loadHistory("c1", 1L));
    }

    @Test
    @DisplayName("归属校验失败返回 null，拒绝加载他人历史")
    void ownerMismatchRejects() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(session("c1", 2L, "active"));
        assertNull(service.loadHistory("c1", 1L));
        verify(messageRepository, never()).findRecentMessages(anyString(), anyInt());
    }

    @Test
    @DisplayName("归属正确时按正序返回 User/Assistant 历史")
    void loadHistoryOrdered() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(session("c1", 1L, "active"));
        when(messageRepository.findRecentMessages("c1", 10)).thenReturn(List.of(
            message("user", "第一轮问题"), message("assistant", "第一轮回答")));
        String history = service.loadHistory("c1", 1L);
        assertTrue(history.contains("User: 第一轮问题"));
        assertTrue(history.contains("Assistant: 第一轮回答"));
        assertTrue(history.indexOf("User:") < history.indexOf("Assistant:"));
    }

    @Test
    @DisplayName("归档会话不参与多轮")
    void archivedSessionNoHistory() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(session("c1", 1L, "archived"));
        assertEquals("", service.loadHistory("c1", 1L));
    }

    @Test
    @DisplayName("归档/异常降级：仓储抛异常时 loadHistory 返回空串")
    void exceptionFailOpen() {
        when(sessionRepository.findBySessionId("c1")).thenThrow(new RuntimeException("db down"));
        assertEquals("", service.loadHistory("c1", 1L));
    }

    @Test
    @DisplayName("append：归属不符时拒绝写入")
    void appendOwnerMismatchRejects() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(session("c1", 2L, "active"));
        service.append("c1", 1L, "q", "a");
        verify(messageRepository, never()).insert(any());
    }

    @Test
    @DisplayName("append：首轮懒创建会话并写入两条消息")
    void appendFirstTurnCreatesSession() {
        when(sessionRepository.findBySessionId("c1")).thenReturn(null);
        when(messageRepository.getMaxSeq("c1")).thenReturn(0, 1);
        service.append("c1", 1L, "问题", "回答");
        verify(sessionRepository).insert(argThat(s -> "kb_qa".equals(s.getScopeSearchType()) && s.getUserId() == 1L));
        verify(messageRepository, times(2)).insert(any());
        verify(sessionRepository).incrementMessageCount("c1");
    }
}
