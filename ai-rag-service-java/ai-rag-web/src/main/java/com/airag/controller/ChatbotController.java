package com.airag.controller;

import com.airag.application.chatbot.ChatbotAgent;
import com.airag.application.chatbot.UserMemoryService;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ChatMessageEntity;
import com.airag.infrastructure.entity.ChatSessionEntity;
import com.airag.infrastructure.entity.ChatUserMemoryEntity;
import com.airag.infrastructure.repository.ChatMessageRepository;
import com.airag.infrastructure.repository.ChatSessionRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 智能聊天机器人 Controller。
 *
 * <p>提供 SSE 流式对话 + 会话 CRUD 接口。</p>
 *
 * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §7</p>
 *
 * @author Copilot
 * @since 2026-07-28
 */
@RestController
@RequestMapping("/rag/chatbot")
public class ChatbotController {

    private static final Logger log = LoggerFactory.getLogger(ChatbotController.class);

    /** SSE 超时时间：10 分钟 */
    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L;

    private final ChatbotAgent chatbotAgent;
    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserMemoryService userMemoryService;

    /** 专用于 SSE 流式推理的后台线程池（非阻塞） */
    private final ExecutorService streamExecutor = Executors.newCachedThreadPool(
        r -> new Thread(r, "chatbot-stream"));

    public ChatbotController(ChatbotAgent chatbotAgent,
                             ChatSessionRepository sessionRepository,
                             ChatMessageRepository messageRepository,
                             UserMemoryService userMemoryService) {
        this.chatbotAgent = chatbotAgent;
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userMemoryService = userMemoryService;
    }

    // ── SSE 流式对话 ──

    /**
     * SSE 流式对话。
     *
     * <p>客户端使用 EventSource 连接此端点，服务端通过 SSE 事件推送推理过程。</p>
     *
     * <p>SSE 事件类型：thinking / tool_start / tool_end / text / references / error / done</p>
     *
     * @param sessionId 会话 ID（必填，必须先通过 POST /sessions 创建）
     * @param message   用户消息文本（必填）
     * @param modelCode 模型 code（可选，为空则使用系统默认模型）
     * @return SseEmitter 实例
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
        @RequestParam("sessionId") String sessionId,
        @RequestParam("message") String message,
        @RequestParam(value = "modelCode", required = false) String modelCode,
        @RequestParam(value = "relationshipExpansion", required = false) String relationshipExpansionJson) {

        SearchRequest.RelationshipExpansion relationshipExpansion = parseRelationshipExpansion(relationshipExpansionJson);
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            throw new RuntimeException("用户未登录");
        }
        // 登录态不跨 SSE 线程：在 HTTP 线程取当前工作空间 teamId，显式传入推理线程，
        // 供工具注册只挂载该团队的外部 MCP 工具（旧 admin 身份为 null，不挂载任何外部工具）
        Long teamId = PermissionHelper.getCurrentUserTeamId();

        log.info("【聊天机器人】SSE流式对话开始 | sessionId={} | userId={} | teamId={} | msgLen={} | modelCode={}",
                sessionId, userId, teamId, message != null ? message.length() : 0, modelCode);

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // 在独立线程中执行流式推理（ChatClient.stream() 是 Reactor 异步调用）
        streamExecutor.execute(() -> {
            chatbotAgent.executeStream(sessionId, message, String.valueOf(userId), teamId, modelCode, emitter, relationshipExpansion);
        });

        // 客户端断开连接时的清理回调
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> log.warn("SSE emitter error: sessionId={}", sessionId, e));

        return emitter;
    }

    private SearchRequest.RelationshipExpansion parseRelationshipExpansion(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            SearchRequest.RelationshipExpansion expansion = new tools.jackson.databind.ObjectMapper()
                    .readValue(json, SearchRequest.RelationshipExpansion.class);
            if (expansion != null) {
                expansion.validate();
            }
            return expansion;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "relationshipExpansion 参数格式错误: " + e.getMessage());
        }
    }

    // ── 会话 CRUD ──

    /**
     * 创建新会话。
     *
     * @param title 会话标题（可选，默认 "新对话"）
     * @return 创建的会话信息
     */
    @PostMapping("/sessions")
    public ApiResponse<ChatSessionEntity> createSession(
        @RequestParam(value = "title", required = false, defaultValue = "新对话") String title) {

        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }

        ChatSessionEntity session = new ChatSessionEntity();
        session.setSessionId(UUID.randomUUID().toString());
        session.setUserId(userId);
        session.setTitle(title);
        session.setStatus("active");
        session.setMessageCount(0);
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());

        ChatSessionEntity saved = sessionRepository.insert(session);
        log.info("Chat session created: sessionId={} userId={}", saved.getSessionId(), userId);

        return ApiResponse.success(saved, TraceIdHolder.getOrCreate());
    }

    /**
     * 获取当前用户的会话列表。
     *
     * @return 会话列表（按更新时间倒序）
     */
    @GetMapping("/sessions")
    public ApiResponse<List<ChatSessionEntity>> listSessions() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }

        List<ChatSessionEntity> sessions = sessionRepository.findByUserId(userId);
        return ApiResponse.success(sessions, TraceIdHolder.getOrCreate());
    }

    /**
     * 获取会话的消息历史。
     *
     * @param sessionId 会话 ID
     * @return 消息列表（按 seq 升序）
     */
    @GetMapping("/sessions/{sessionId}/messages")
    public ApiResponse<List<ChatMessageEntity>> getMessages(
        @PathVariable("sessionId") String sessionId) {

        List<ChatMessageEntity> messages = messageRepository.findBySessionId(sessionId);

        // 可选：从消息内容中构建纯文本摘要
        return ApiResponse.success(messages, TraceIdHolder.getOrCreate());
    }

    /**
     * 删除会话（物理删除会话及其所有消息）。
     *
     * @param sessionId 会话 ID
     * @return 删除结果
     */
    @DeleteMapping("/sessions/{sessionId}")
    public ApiResponse<Map<String, Object>> deleteSession(
        @PathVariable("sessionId") String sessionId) {

        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }

        // 校验会话归属
        ChatSessionEntity session = sessionRepository.findBySessionId(sessionId);
        if (session == null) {
            return ApiResponse.fail("404", "会话不存在", TraceIdHolder.getOrCreate());
        }
        if (!userId.equals(session.getUserId())) {
            return ApiResponse.fail("403", "无权操作该会话", TraceIdHolder.getOrCreate());
        }

        // 先删消息，再删会话
        messageRepository.deleteBySessionId(sessionId);
        sessionRepository.deleteBySessionId(sessionId);

        log.info("Chat session deleted: sessionId={} userId={}", sessionId, userId);
        return ApiResponse.success(Map.of("sessionId", sessionId, "deleted", true), TraceIdHolder.getOrCreate());
    }

    /**
     * 重命名会话。
     *
     * @param sessionId 会话 ID
     * @param title     新标题
     * @return 更新后的会话信息
     */
    @PutMapping("/sessions/{sessionId}")
    public ApiResponse<ChatSessionEntity> renameSession(
        @PathVariable("sessionId") String sessionId,
        @RequestParam("title") String title) {

        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }

        ChatSessionEntity session = sessionRepository.findBySessionId(sessionId);
        if (session == null) {
            return ApiResponse.fail("404", "会话不存在", TraceIdHolder.getOrCreate());
        }
        if (!userId.equals(session.getUserId())) {
            return ApiResponse.fail("403", "无权操作该会话", TraceIdHolder.getOrCreate());
        }

        sessionRepository.updateTitle(sessionId, title);
        session.setTitle(title);

        log.info("Chat session renamed: sessionId={} title={}", sessionId, title);
        return ApiResponse.success(session, TraceIdHolder.getOrCreate());
    }

    // ── 长期记忆管理 ──

    /** 列出当前用户的全部长期记忆。 */
    @GetMapping("/memories")
    public ApiResponse<List<ChatUserMemoryEntity>> listMemories() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(userMemoryService.listMemories(String.valueOf(userId)),
            TraceIdHolder.getOrCreate());
    }

    /** 手动添加一条长期记忆（用户显式说“记住 xxx”时也可由前端调用）。 */
    @PostMapping("/memories")
    public ApiResponse<ChatUserMemoryEntity> addMemory(
        @RequestParam("content") String content) {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }
        try {
            ChatUserMemoryEntity memory = userMemoryService.addManualMemory(String.valueOf(userId), content);
            return ApiResponse.success(memory, TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 删除一条长期记忆。 */
    @DeleteMapping("/memories/{memoryId}")
    public ApiResponse<Map<String, Object>> deleteMemory(
        @PathVariable("memoryId") String memoryId) {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }
        boolean deleted = userMemoryService.deleteMemory(String.valueOf(userId), memoryId);
        if (!deleted) {
            return ApiResponse.fail("404", "记忆不存在", TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(Map.of("memoryId", memoryId, "deleted", true),
            TraceIdHolder.getOrCreate());
    }

    /** 清空当前用户的全部长期记忆。 */
    @DeleteMapping("/memories")
    public ApiResponse<Map<String, Object>> clearMemories() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
        }
        int count = userMemoryService.clearMemories(String.valueOf(userId));
        return ApiResponse.success(Map.of("deleted", count), TraceIdHolder.getOrCreate());
    }
}
