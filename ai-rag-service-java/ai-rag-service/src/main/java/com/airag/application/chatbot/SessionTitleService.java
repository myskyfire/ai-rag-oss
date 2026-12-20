package com.airag.application.chatbot;

import com.airag.infrastructure.repository.ChatSessionRepository;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 会话标题自动生成服务。
 *
 * <p>采用业界主流的三级策略（对标 WorkBuddy / Claude Code）：</p>
 * <ol>
 *   <li><b>首句占位</b>：用户发出首条消息时，立即用第一句话截断作为占位标题并落库，
 *       会话名即时可读、刷新不丢；</li>
 *   <li><b>LLM 改写</b>：首轮回答完成后，异步调用同一个 LLM 把首句改写成 8-16 字短标题；</li>
 *   <li><b>用户改名锁定</b>：改写落库走 CAS（仅当标题仍等于占位值时写入），
 *       用户若在期间手动改名，改写自动跳过，绝不覆盖用户意图。</li>
 * </ol>
 *
 * <p>刻意复用当前会话已解析的 ChatModel，不新增任何模型配置项；
 * 生成失败只记日志、保留占位标题，不影响主对话链路。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Service
public class SessionTitleService {

    private static final Logger log = LoggerFactory.getLogger(SessionTitleService.class);

    /** 占位标题最大长度（首句截断） */
    private static final int PLACEHOLDER_MAX_LEN = 30;
    /** LLM 改写标题最大长度 */
    private static final int GENERATED_MAX_LEN = 24;

    private static final String TITLE_SYSTEM_PROMPT = """
        你是一个对话标题生成器。根据用户的第一个问题，生成一个简短、准确的中文标题。
        【要求】
        1. 8-16 个汉字，最多不超过 24 字；
        2. 概括用户真正想做的事，不要复述整句话、不要以"用户问"开头；
        3. 只输出标题文本本身，不要引号、书名号、句号等任何标点，不要任何解释或前后缀；
        4. 不要输出 Markdown，不要换行。
        """;

    private final ChatSessionRepository sessionRepository;

    @Value("${rag.chatbot.title-generation.enabled:true}")
    private boolean enabled;

    /** LLM 改写超时（毫秒）：超时则保留首句占位标题，绝不拖累对话主流程。 */
    private static final long GENERATE_TIMEOUT_MS = 8000L;

    /** 标题生成线程池：daemon 线程不阻塞 JVM 退出。 */
    private final ExecutorService titleExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "chatbot-title-gen");
        t.setDaemon(true);
        return t;
    });

    public SessionTitleService(ChatSessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    @PreDestroy
    public void shutdown() {
        titleExecutor.shutdownNow();
    }

    // ── 1. 首句占位 ──

    /**
     * 从用户首条消息派生占位标题（纯字符串截断，零成本、零延迟）。
     *
     * @return 占位标题（已去换行/空白/尾部标点）；消息过短时返回兜底值
     */
    public static String placeholder(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return "新对话";
        }
        String text = userMessage.replaceAll("\\s+", " ").trim();
        if (text.length() > PLACEHOLDER_MAX_LEN) {
            text = text.substring(0, PLACEHOLDER_MAX_LEN);
        }
        text = stripTrailingPunctuation(text).trim();
        if (text.isEmpty()) {
            return "新对话";
        }
        return text;
    }

    // ── 2. LLM 改写（异步） ──

    /**
     * 首轮回答完成后改写标题，返回最终标题（供 SSE 推送）。
     *
     * <p>在独立线程池执行并设超时上限，超时/失败均返回 null、保留首句占位标题，
     * 绝不拖累对话主流程。使用主对话已解析的同一个 ChatModel，不新增模型配置；
     * 生成结果通过 CAS 落库——仅当标题仍等于占位值时写入，用户手动改名后自动跳过。</p>
     *
     * @return 最终标题（改写成功）；null 表示保留占位标题
     */
    public String generateAndApply(OpenAiChatModel chatModel, String sessionId,
                                   String userMessage, String placeholderTitle) {
        if (!enabled || chatModel == null || sessionId == null
            || placeholderTitle == null || userMessage == null) {
            return null;
        }
        try {
            CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
                String raw = ChatClient.builder(chatModel).build()
                    .prompt()
                    .system(TITLE_SYSTEM_PROMPT)
                    .user("用户的第一个问题：" + trimTo(userMessage, 500))
                    .call()
                    .content();
                return sanitize(raw);
            }, titleExecutor);

            String title;
            try {
                title = future.get(GENERATE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                log.warn("【会话标题】改写超时({}ms)，保留占位标题 | sessionId={}",
                    GENERATE_TIMEOUT_MS, sessionId);
                return null;
            }

            if (title == null) {
                log.debug("【会话标题】LLM 结果不合格，保留占位标题 | sessionId={}", sessionId);
                return null;
            }

            // CAS：仅当标题仍是占位值时覆盖，用户手动改名则跳过
            int rows = sessionRepository.updateTitleIfCurrent(sessionId, placeholderTitle, title);
            if (rows > 0) {
                log.info("【会话标题】改写成功 | sessionId={} title={}", sessionId, title);
                return title;
            }
            log.info("【会话标题】标题已被用户修改，跳过自动改写 | sessionId={}", sessionId);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("【会话标题】改写被打断，保留占位标题 | sessionId={}", sessionId);
            return null;
        } catch (Exception e) {
            log.warn("【会话标题】改写失败，保留占位标题 | sessionId={}", sessionId, e);
            return null;
        }
    }

    // ── 内部辅助 ──

    /** 清洗 LLM 输出：取首行、去包装/标点、限长、过短则判为不合格。 */
    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        // 去掉模型偶尔包裹的引号 / 书名号 / Markdown 加粗
        text = text.replaceAll("^[\"'“”‘’《》*#\\s]+", "")
                   .replaceAll("[\"'“”‘’《》*#\\s]+$", "");
        // 取第一行，去掉常见前缀
        int nl = text.indexOf('\n');
        if (nl > 0) {
            text = text.substring(0, nl);
        }
        text = text.replaceFirst("^(标题|标题：|Title:|title:)\\s*", "").trim();
        text = stripTrailingPunctuation(text).trim();
        if (text.length() < 2) {
            return null;
        }
        if (text.length() > GENERATED_MAX_LEN) {
            text = text.substring(0, GENERATED_MAX_LEN);
        }
        return text;
    }

    private static String stripTrailingPunctuation(String text) {
        return text.replaceAll("[。.!！?？,，、;；:：…\\-—]+$", "");
    }

    private static String trimTo(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
