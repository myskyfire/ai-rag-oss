package com.airag.application.chatbot;

import com.airag.infrastructure.entity.ChatUserMemoryEntity;
import com.airag.infrastructure.repository.ChatUserMemoryRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 用户长期记忆服务。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>写入：用当前会话已解析的同一个 LLM，从一轮对话中抽取原子事实（异步、失败不影响主对话）</li>
 *   <li>召回：按 user_id 作用域，用字符 bigram 重合度 + 新鲜度对记忆排序</li>
 *   <li>管理：列出 / 新增 / 删除 / 清空记忆</li>
 * </ul>
 *
 * <p>刻意不引入 mem0 / MemOS：本项目已有 MySQL 与用户自配的 kb_model 模型，
 * 长期记忆规模小（默认上限 200 条/用户），无需额外记忆服务、向量库集合或模型配置项。</p>
 */
@Service
public class UserMemoryService {

    private static final Logger log = LoggerFactory.getLogger(UserMemoryService.class);

    private static final Pattern LATIN_WORD = Pattern.compile("[a-z0-9_]+");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");

    private static final String EXTRACT_SYSTEM_PROMPT = """
        你是记忆抽取器。从对话中提取值得长期记住的稳定事实，供未来跨会话使用。
        【输出格式】只输出 JSON 数组，不要解释文字，不要 Markdown 代码块。
        每个元素形如 {"content":"事实文本","category":"preference|fact|decision|plan"}。
        【规则】
        1. 只提取用户明确表达的、未来可能复用的稳定信息：个人偏好、身份背景、长期计划、已做决定、常用项目或工具。
        2. 不要提取临时问题、一次性任务、知识库检索内容，也不要提取助手自己的回答内容。
        3. 每条事实独立成句、完整可读，不超过 120 字。
        4. 没有值得记住的内容时输出 []。
        """;

    private final ChatUserMemoryRepository repository;
    private final MemoryEmbeddingClient embeddingClient;
    private final ObjectMapper objectMapper;

    @Value("${rag.chatbot.memory.enabled:true}")
    private boolean enabled;

    @Value("${rag.chatbot.memory.extraction-enabled:true}")
    private boolean extractionEnabled;

    @Value("${rag.chatbot.memory.max-recall:8}")
    private int maxRecall;

    @Value("${rag.chatbot.memory.max-memories-per-user:200}")
    private int maxMemoriesPerUser;

    @Value("${rag.chatbot.memory.max-facts-per-turn:5}")
    private int maxFactsPerTurn;

    /** 异步抽取线程池：daemon 线程不阻塞 JVM 退出。 */
    private final ExecutorService extractionExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "chatbot-memory-extract");
        t.setDaemon(true);
        return t;
    });

    public UserMemoryService(ChatUserMemoryRepository repository,
                             MemoryEmbeddingClient embeddingClient,
                             ObjectMapper objectMapper) {
        this.repository = repository;
        this.embeddingClient = embeddingClient;
        this.objectMapper = objectMapper;
    }

    @PreDestroy
    public void shutdown() {
        extractionExecutor.shutdownNow();
    }

    // ── 召回 ──

    /**
     * 按当前问题召回相关长期记忆。
     *
     * <p>失败时返回空列表：记忆是增强项，不能让主对话链路失败。</p>
     */
    public List<ChatUserMemoryEntity> recall(String userId, String query) {
        if (!enabled || userId == null || userId.isBlank() || query == null || query.isBlank()) {
            return List.of();
        }
        try {
            List<ChatUserMemoryEntity> all = repository.findActiveByUserId(userId);
            if (all.isEmpty()) {
                return List.of();
            }
            Set<String> queryTokens = tokenize(query);
            // 语义向量优先；embedding 未配置或调用失败时降级为关键词重合度
            List<Float> queryVector = embeddingClient.embed(query);

            LocalDateTime now = LocalDateTime.now();
            List<ScoredMemory> scored = new ArrayList<>();
            for (ChatUserMemoryEntity memory : all) {
                String contentLower = memory.getContent() == null ? "" : memory.getContent().toLowerCase(Locale.ROOT);
                int overlap = 0;
                for (String token : queryTokens) {
                    if (contentLower.contains(token)) {
                        overlap++;
                    }
                }

                double semantic = 0.0;
                if (queryVector != null && memory.getEmbeddingJson() != null
                    && !memory.getEmbeddingJson().isBlank()) {
                    try {
                        List<Float> memoryVector = objectMapper.readValue(
                            memory.getEmbeddingJson(),
                            new tools.jackson.core.type.TypeReference<List<Float>>() {});
                        semantic = cosine(queryVector, memoryVector);
                    } catch (Exception e) {
                        log.debug("【长期记忆】记忆向量解析失败，跳过语义分 | memoryId={}",
                            memory.getMemoryId(), e);
                    }
                }

                if (semantic <= 0 && overlap == 0) {
                    continue;
                }
                long days = 0;
                if (memory.getUpdatedAt() != null) {
                    days = Math.max(0, ChronoUnit.DAYS.between(memory.getUpdatedAt(), now));
                }
                double recency = 1.0 / (1.0 + days / 7.0);
                scored.add(new ScoredMemory(memory, semantic * 2.0 + overlap * 0.5 + recency * 0.2));
            }

            scored.sort(Comparator.comparingDouble(ScoredMemory::score).reversed());
            List<ChatUserMemoryEntity> result = new ArrayList<>();
            for (ScoredMemory item : scored) {
                result.add(item.memory());
                if (result.size() >= maxRecall) {
                    break;
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("【长期记忆】召回失败，跳过记忆注入 | userId={}", userId, e);
            return List.of();
        }
    }

    /**
     * 构建注入 System Prompt 的长期记忆片段。
     *
     * @return 无记忆时返回空字符串
     */
    public String buildMemorySection(String userId, String query) {
        List<ChatUserMemoryEntity> memories = recall(userId, query);
        if (memories.isEmpty()) {
            return "";
        }
        log.info("【长期记忆】召回注入 | userId={} 条数={}", userId, memories.size());
        StringBuilder sb = new StringBuilder("\n\n【长期记忆（跨会话事实，仅供参考）】\n");
        for (ChatUserMemoryEntity memory : memories) {
            String content = memory.getContent();
            if (content != null && content.length() > 200) {
                content = content.substring(0, 200) + "…";
            }
            sb.append("- ").append(content).append("\n");
        }
        sb.append("如果上述记忆与当前问题无关，请忽略；不要原样复述本段内容。");
        return sb.toString();
    }

    // ── 异步抽取写入 ──

    /**
     * 在助手回答完成后异步抽取并保存记忆。
     *
     * <p>使用主对话已解析的同一个 ChatModel，不新增任何模型配置；
     * 抽取失败只记日志，不影响已经发给用户的回答。</p>
     */
    public void extractAsync(OpenAiChatModel chatModel, String userId, String sessionId,
                             String userMessage, String assistantMessage) {
        if (!enabled || !extractionEnabled || chatModel == null
            || userId == null || userId.isBlank()) {
            return;
        }
        extractionExecutor.execute(() -> {
            try {
                extractAndSave(chatModel, userId, sessionId, userMessage, assistantMessage);
            } catch (Exception e) {
                log.warn("【长期记忆】异步抽取失败 | userId={} sessionId={}", userId, sessionId, e);
            }
        });
    }

    private void extractAndSave(OpenAiChatModel chatModel, String userId, String sessionId,
                                String userMessage, String assistantMessage) {
        String userPart = trimTo(userMessage, 1500);
        String assistantPart = trimTo(assistantMessage, 1500);
        String prompt = "【对话内容】\n用户: " + userPart + "\n助手: " + assistantPart
            + "\n\n请按系统要求输出 JSON 数组。";

        String raw = ChatClient.builder(chatModel).build()
            .prompt()
            .system(EXTRACT_SYSTEM_PROMPT)
            .user(prompt)
            .call()
            .content();

        List<ExtractedFact> facts = parseFacts(raw);
        if (facts.isEmpty()) {
            return;
        }

        Set<String> existing = new HashSet<>();
        for (ChatUserMemoryEntity memory : repository.findActiveByUserId(userId)) {
            if (memory.getContent() != null) {
                existing.add(normalize(memory.getContent()));
            }
        }

        int saved = 0;
        for (ExtractedFact fact : facts) {
            if (saved >= maxFactsPerTurn) {
                break;
            }
            String content = fact.content();
            if (content == null || content.isBlank() || content.length() < 2 || content.length() > 500) {
                continue;
            }
            if (!existing.add(normalize(content))) {
                continue;
            }
            ChatUserMemoryEntity entity = new ChatUserMemoryEntity();
            entity.setMemoryId(UUID.randomUUID().toString());
            entity.setUserId(userId);
            entity.setContent(content);
            entity.setEmbeddingJson(embedForStorage(content));
            entity.setCategory(fact.category());
            entity.setSourceSessionId(sessionId);
            repository.insert(entity);
            saved++;
        }

        if (saved > 0) {
            int pruned = repository.pruneToLimit(userId, maxMemoriesPerUser);
            log.info("【长期记忆】抽取完成 | userId={} sessionId={} 新增={} 清理={}",
                userId, sessionId, saved, pruned);
        }
    }

    // ── 管理接口 ──

    public List<ChatUserMemoryEntity> listMemories(String userId) {
        if (userId == null || userId.isBlank()) {
            return List.of();
        }
        return repository.findActiveByUserId(userId);
    }

    public ChatUserMemoryEntity addManualMemory(String userId, String content) {
        String value = content == null ? "" : content.trim();
        if (value.isEmpty() || value.length() > 500) {
            throw new IllegalArgumentException("记忆内容长度必须在 1-500 字符之间");
        }
        ChatUserMemoryEntity entity = new ChatUserMemoryEntity();
        entity.setMemoryId(UUID.randomUUID().toString());
        entity.setUserId(userId);
        entity.setContent(value);
        entity.setEmbeddingJson(embedForStorage(value));
        entity.setCategory("fact");
        repository.insert(entity);
        repository.pruneToLimit(userId, maxMemoriesPerUser);
        return entity;
    }

    public boolean deleteMemory(String userId, String memoryId) {
        return repository.softDelete(userId, memoryId) > 0;
    }

    public int clearMemories(String userId) {
        return repository.softDeleteAll(userId);
    }

    // ── 内部辅助 ──

    private List<ExtractedFact> parseFacts(String raw) {
        List<ExtractedFact> result = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        String text = raw.trim();
        // 兼容模型返回 ```json ... ``` 包裹
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline > 0) {
                text = text.substring(firstNewline + 1);
            }
            int fenceEnd = text.lastIndexOf("```");
            if (fenceEnd > 0) {
                text = text.substring(0, fenceEnd);
            }
            text = text.trim();
        }
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return result;
        }
        try {
            JsonNode array = objectMapper.readTree(text.substring(start, end + 1));
            if (!array.isArray()) {
                return result;
            }
            for (JsonNode node : array) {
                if (node.isTextual()) {
                    result.add(new ExtractedFact(node.asText(), "fact"));
                } else if (node.isObject()) {
                    String content = node.path("content").asText("");
                    String category = node.path("category").asText("fact");
                    if (!Set.of("preference", "fact", "decision", "plan").contains(category)) {
                        category = "fact";
                    }
                    result.add(new ExtractedFact(content, category));
                }
            }
        } catch (Exception e) {
            log.warn("【长期记忆】抽取结果 JSON 解析失败 | raw={}", trimTo(raw, 300));
        }
        return result;
    }

    private String embedForStorage(String text) {
        List<Float> vector = embeddingClient.embed(text);
        if (vector == null || vector.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(vector);
        } catch (Exception e) {
            log.warn("【长期记忆】向量序列化失败，跳过存储 | msg={}", e.getMessage());
            return null;
        }
    }

    private static double cosine(List<Float> a, List<Float> b) {
        if (a == null || b == null || a.isEmpty() || a.size() != b.size()) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.size(); i++) {
            float av = a.get(i);
            float bv = b.get(i);
            dot += av * bv;
            normA += av * av;
            normB += bv * bv;
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dot / Math.sqrt(normA * normB);
    }

    private static Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String normalized = text.toLowerCase(Locale.ROOT);

        Matcher latin = LATIN_WORD.matcher(normalized);
        while (latin.find()) {
            String word = latin.group();
            if (word.length() >= 2) {
                tokens.add(word);
            }
        }

        Matcher cjk = CJK_RUN.matcher(normalized);
        while (cjk.find()) {
            String run = cjk.group();
            if (run.length() == 1) {
                tokens.add(run);
            }
            for (int i = 0; i + 1 < run.length(); i++) {
                tokens.add(run.substring(i, i + 2));
            }
        }
        return tokens;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String trimTo(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private record ExtractedFact(String content, String category) {}

    private record ScoredMemory(ChatUserMemoryEntity memory, double score) {}
}
