package com.airag.application.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.airag.infrastructure.entity.ChatUserMemoryEntity;
import com.airag.infrastructure.repository.ChatUserMemoryRepository;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class UserMemoryServiceTest {

    @Mock
    private ChatUserMemoryRepository repository;

    @Mock
    private MemoryEmbeddingClient embeddingClient;

    private UserMemoryService service;

    @BeforeEach
    void setUp() {
        service = new UserMemoryService(repository, embeddingClient, new ObjectMapper());
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "extractionEnabled", true);
        ReflectionTestUtils.setField(service, "maxRecall", 2);
        ReflectionTestUtils.setField(service, "maxFactsPerTurn", 5);
        ReflectionTestUtils.setField(service, "maxMemoriesPerUser", 200);
    }

    @Test
    void recall_onlyReturnsMemoriesOverlappingWithQuery() {
        when(repository.findActiveByUserId("u1")).thenReturn(List.of(
            memory("m1", "用户偏好 Java 后端开发"),
            memory("m2", "用户喜欢看科幻电影"),
            memory("m3", "项目使用 Spring Boot 框架")));

        List<ChatUserMemoryEntity> result = service.recall("u1", "Java");

        assertTrue(result.stream().anyMatch(m -> "m1".equals(m.getMemoryId())));
        assertFalse(result.stream().anyMatch(m -> "m2".equals(m.getMemoryId())));
    }

    @Test
    void recall_usesEmbeddingWhenKeywordsDoNotOverlap() throws Exception {
        ChatUserMemoryEntity java = memory("m1", "用户偏好 Java 后端开发");
        java.setEmbeddingJson("[1.0,0.0]");
        ChatUserMemoryEntity movie = memory("m2", "用户喜欢看科幻电影");
        movie.setEmbeddingJson("[0.0,1.0]");
        when(repository.findActiveByUserId("u1")).thenReturn(List.of(java, movie));
        when(embeddingClient.embed("我平时用什么编程语言")).thenReturn(List.of(1.0f, 0.0f));

        List<ChatUserMemoryEntity> result = service.recall("u1", "我平时用什么编程语言");

        assertEquals(1, result.size());
        assertEquals("m1", result.get(0).getMemoryId());
    }

    @Test
    void recall_respectsMaxRecallLimit() {
        when(repository.findActiveByUserId("u1")).thenReturn(List.of(
            memory("m1", "用户偏好 Java"),
            memory("m2", "用户偏好 Python"),
            memory("m3", "用户偏好 Go")));

        List<ChatUserMemoryEntity> result = service.recall("u1", "用户偏好");

        assertEquals(2, result.size());
    }

    @Test
    void buildMemorySection_includesRecalledFacts() {
        when(repository.findActiveByUserId("u1"))
            .thenReturn(List.of(memory("m1", "用户偏好 Java 后端开发")));

        String section = service.buildMemorySection("u1", "Java");

        assertTrue(section.contains("长期记忆"));
        assertTrue(section.contains("用户偏好 Java 后端开发"));
    }

    @Test
    void buildMemorySection_returnsEmptyWhenNoMemory() {
        when(repository.findActiveByUserId("u1")).thenReturn(List.of());

        assertEquals("", service.buildMemorySection("u1", "Java"));
    }

    @Test
    void addManualMemory_rejectsBlankAndOverlongContent() {
        assertThrows(IllegalArgumentException.class, () -> service.addManualMemory("u1", "   "));
        assertThrows(IllegalArgumentException.class,
            () -> service.addManualMemory("u1", "x".repeat(501)));
    }

    @Test
    void deleteMemory_returnsFalseWhenRepositoryReportsNoMatch() {
        when(repository.softDelete("u1", "missing")).thenReturn(0);

        assertFalse(service.deleteMemory("u1", "missing"));
    }

    @Test
    void recall_returnsEmptyWhenDisabled() {
        ReflectionTestUtils.setField(service, "enabled", false);

        assertTrue(service.recall("u1", "Java").isEmpty());
    }

    private static ChatUserMemoryEntity memory(String memoryId, String content) {
        ChatUserMemoryEntity entity = new ChatUserMemoryEntity();
        entity.setMemoryId(memoryId);
        entity.setUserId("u1");
        entity.setContent(content);
        entity.setCategory("fact");
        entity.setIsActive(1);
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }
}
