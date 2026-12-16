package com.airag.application.search;

import com.airag.infrastructure.entity.ChatMessageEntity;
import com.airag.infrastructure.entity.ChatSessionEntity;
import com.airag.infrastructure.repository.ChatMessageRepository;
import com.airag.infrastructure.repository.ChatSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 知识库问答的多轮上下文服务（P1-5）。
 *
 * <p>复用 Chatbot 的 {@code chat_session}/{@code chat_message} 表与仓储，但以
 * {@code scope_search_type='kb_qa'} 标记来源，与 Chatbot 会话隔离，避免两套会话混读。</p>
 *
 * <p>安全：加载历史时强制校验会话归属（session.userId == 当前 userId），
 * 归属不符返回 null（拒绝），绝不把他人对话注入到当前用户的 prompt。</p>
 *
 * <p>韧性：历史读写是增强能力，任何异常都 fail-open（降级为单轮/不记录），
 * 不影响问答主链路可用性。默认关闭（{@code rag.ask.conversation-enabled=false}）。</p>
 */
@Component
public class AskConversationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AskConversationService.class);
    private static final String SCOPE_KB_QA = "kb_qa";

    @Value("${rag.ask.conversation-enabled:false}")
    private boolean enabled = false;

    /** 注入 prompt 的最大历史消息条数（user/assistant 各算一条）。 */
    @Value("${rag.ask.conversation-max-history:10}")
    private int maxHistory = 10;

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;

    public AskConversationService(ChatSessionRepository sessionRepository,
                                  ChatMessageRepository messageRepository) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
    }

    public boolean isEnabled() { return enabled; }

    /**
     * 加载历史对话文本（按时间正序，User/Assistant 交替）。
     *
     * @return null 表示会话归属不符（调用方须放弃本次多轮）；空串表示无历史/关闭/异常。
     */
    public String loadHistory(String conversationId, Long userId) {
        if (!enabled || conversationId == null || conversationId.isBlank()) {
            return "";
        }
        try {
            ChatSessionEntity session = sessionRepository.findBySessionId(conversationId);
            if (session == null) {
                return ""; // 首轮，尚无会话
            }
            if (!Objects.equals(session.getUserId(), userId)) {
                LOGGER.warn("【多轮问答】会话归属校验失败，拒绝加载历史 | conversationId={} | sessionUserId={} | userId={}",
                    conversationId, session.getUserId(), userId);
                return null;
            }
            if (session.getStatus() != null && !"active".equals(session.getStatus())) {
                return ""; // 归档会话不参与多轮
            }
            List<ChatMessageEntity> messages = messageRepository.findRecentMessages(conversationId, maxHistory);
            StringBuilder sb = new StringBuilder();
            for (ChatMessageEntity msg : messages) {
                String role = "assistant".equals(msg.getRole()) ? "Assistant" : "User";
                String content = msg.getContent() == null ? "" : msg.getContent();
                sb.append(role).append(": ").append(truncate(content, 2000)).append('\n');
            }
            return sb.toString().trim();
        } catch (RuntimeException e) {
            LOGGER.warn("【多轮问答】加载历史失败，降级为单轮 | conversationId={} | reason={}",
                conversationId, e.getMessage());
            return "";
        }
    }

    /** 追加一轮问答（user + assistant 两条消息）；会话不存在时懒创建。 */
    public void append(String conversationId, Long userId, String question, String answer) {
        if (!enabled || conversationId == null || conversationId.isBlank()) {
            return;
        }
        try {
            ChatSessionEntity session = sessionRepository.findBySessionId(conversationId);
            if (session == null) {
                session = new ChatSessionEntity();
                session.setSessionId(conversationId);
                session.setUserId(userId);
                session.setStatus("active");
                session.setScopeSearchType(SCOPE_KB_QA);
                session.setMessageCount(0);
                session.setTitle(truncate(question, 60));
                sessionRepository.insert(session);
            } else if (!Objects.equals(session.getUserId(), userId)) {
                LOGGER.warn("【多轮问答】会话归属校验失败，拒绝写入 | conversationId={}", conversationId);
                return;
            }
            saveMessage(conversationId, "user", question);
            saveMessage(conversationId, "assistant", answer);
            sessionRepository.incrementMessageCount(conversationId);
            LOGGER.info("【多轮问答】历史已记录 | conversationId={} | userId={}", conversationId, userId);
        } catch (RuntimeException e) {
            LOGGER.warn("【多轮问答】保存历史失败，不影响问答 | conversationId={} | reason={}",
                conversationId, e.getMessage());
        }
    }

    private void saveMessage(String sessionId, String role, String content) {
        ChatMessageEntity msg = new ChatMessageEntity();
        msg.setMessageId(UUID.randomUUID().toString());
        msg.setSessionId(sessionId);
        msg.setRole(role);
        msg.setContent(content == null ? "" : content);
        msg.setSeq(messageRepository.getMaxSeq(sessionId) + 1);
        messageRepository.insert(msg);
    }

    private static String truncate(String value, int maxChars) {
        if (value == null) return "";
        return value.length() <= maxChars ? value : value.substring(0, maxChars) + "…";
    }
}
