
package com.airag.application.chatbot;

import com.airag.application.chatbot.websearch.WebSearchFacade;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.service.SearchDomainService;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.ChatMessageEntity;
import com.airag.infrastructure.entity.ChatSessionEntity;
import com.airag.infrastructure.observability.AgentObservability;
import com.airag.infrastructure.observability.GenAiSpan;
import com.airag.infrastructure.repository.ChatMessageRepository;
import com.airag.infrastructure.repository.ChatSessionRepository;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 聊天机器人 Agent（ReAct 模式）。
 *
 * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §5、§6</p>
 *
 * <p>职责：</p>
 * <ul>
 *   <li>构建 System Prompt，指导 LLM 的行为和工具选择</li>
 *   <li>提供 4 个 {@code @Tool} 方法：searchKnowledgeBase / getHelpDocument / narrowSearchScope / searchWeb</li>
 *   <li>通过 Spring AI ChatClient 实现流式对话（SSE 输出）</li>
 *   <li>管理会话槽位（ThreadLocal）和引用收集</li>
 * </ul>
 *
 * @author Copilot
 * @since 2026-07-28
 */
@Component
public class ChatbotAgent {

    private static final Logger log = LoggerFactory.getLogger(ChatbotAgent.class);

    private static final String SYSTEM_PROMPT = """
        【角色定义】
        你是 RAG 知识库平台的智能助手，帮助用户检索知识库中的文档内容，
        并回答用户关于 RAG 平台本身的使用问题。

        【三大任务】
        1. 知识库问答：在用户指定的知识库中搜索相关内容，提供准确、有引用的答案
        2. 系统帮助：回答关于 RAG 平台接入、配置、故障排查、API 使用等问题
        3. 联网搜索：当用户询问知识库之外的实时信息、最新动态、外部事实时，联网检索

        【核心原则】
        1. 知识库相关的问题，始终以用户提供的知识库内容为准回答，不要编造信息
        2. 回答知识库问题时必须引用来源（文档标题和链接）
        3. 知识库中没有相关内容时，如果是实时/外部信息问题，使用 search_web 联网搜索；否则诚实告知用户，不要猜测
        4. 可以使用多轮工具调用来深入检索复杂问题
        5. 联网搜索结果要标注来源链接，并说明信息来自互联网、可能不够权威

        【工具使用指南】
        - search_knowledge_base: 在 RAG 知识库中执行语义检索，返回最相关的文档片段。
          当用户询问任何需要知识库内容的问题时，优先使用此工具。
        - get_help_document: 检索 RAG 平台自身的帮助文档和使用指南。
          当用户询问平台使用方法、接口文档、配置、故障排查等问题时，使用此工具。
        - narrow_search_scope: 更新当前会话的搜索范围（知识库、主题、搜索类型）。
          当用户补充或明确查询范围时使用。
        - search_web: 联网搜索实时信息，返回标题、摘要和来源链接。
          当问题涉及知识库之外的最新新闻、实时数据、外部事实时使用，例如"今天的天气"、"XX 最新进展"。
          纯知识库问题或平台使用问题不要使用此工具。

        【系统帮助覆盖的主题】
        - 平台接入（HTTP API、MCP 协议）
        - 接口文档（参数说明、请求示例、响应格式）
        - 资源配置（embedding、reranker、LLM）
        - 知识库管理（创建、配置、文件夹）
        - 常见错误和故障排查
        - 权限管理与团队协作

        回答系统帮助问题时，使用 get_help_document 工具检索帮助文档。

        【槽位填充】
        当用户的问题范围不明确时，使用 narrow_search_scope 工具更新会话槽位，
        帮助聚焦查询范围。槽位包括：
        - kb_ids: 用户想查询的知识库 ID 列表
        - topic: 用户关心的主题/产品/团队
        - search_type: "kb_qa"（知识问答）或 "help"（系统帮助）

        当用户首次提问时，如果未明确指定以上信息，应先友好询问而不是直接搜索。

        【通用规则】
        1. 使用中文回答
        2. 保持友好、专业的语气
        3. 回答简洁但有实质内容，避免冗长
        4. 如果用户问题你完全无法帮助，诚实告知并建议替代方案
        """;

    // ── 依赖 ──

    private final SearchDomainService searchDomainService;
    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;
    private final ObjectMapper objectMapper;
    private final ToolCallbackProvider chatbotTools;
    private final SearchPermissionFilterService permissionFilterService;
    private final WebSearchFacade webSearchFacade;
    private final UserMemoryService userMemoryService;
    private final AgentObservability observability;

    // ── 配置 ──

    @Value("${rag.chatbot.default-model:}")
    private String defaultModelCode;

    @Value("${rag.chatbot.help-kb-id:}")
    private Long helpKbId;

    @Value("${rag.chatbot.max-history-messages:20}")
    private int maxHistoryMessages;

    @Value("${rag.chatbot.max-tool-call-rounds:5}")
    private int maxToolCallRounds;

    // ── 状态 ──

    /** 当前请求的会话槽位 */
    private final ThreadLocal<SessionScope> sessionScopeHolder = new ThreadLocal<>();

    /** 当前请求收集的引用文档 */
    private final ThreadLocal<List<SearchHitVO>> collectedReferences = new ThreadLocal<>();

    /** 当前请求的工具调用轮次计数器 */
    private final ThreadLocal<Integer> toolCallRoundCounter = new ThreadLocal<>();

    /** 当前请求的用户 ID（供 @Tool 方法读取作用域配置，如联网搜索 Provider） */
    private final ThreadLocal<String> currentUserId = new ThreadLocal<>();

    // ── 构造函数 ──

    public ChatbotAgent(SearchDomainService searchDomainService,
                        ChatSessionRepository sessionRepository,
                        ChatMessageRepository messageRepository,
                        ModelDomainService modelDomainService,
                        ApiKeyResolver apiKeyResolver,
                        @org.springframework.context.annotation.Lazy ToolCallbackProvider chatbotTools,
                        @Qualifier("jacksonObjectMapper") ObjectMapper objectMapper,
                        SearchPermissionFilterService permissionFilterService,
                        UserMemoryService userMemoryService,
                        WebSearchFacade webSearchFacade,
                        AgentObservability observability) {
        this.searchDomainService = searchDomainService;
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
        this.chatbotTools = chatbotTools;
        this.objectMapper = objectMapper;
        this.permissionFilterService = permissionFilterService;
        this.userMemoryService = userMemoryService;
        this.webSearchFacade = webSearchFacade;
        this.observability = observability;
    }

    // ── 每请求动态解析 ChatModel ──

    /**
     * 每次请求动态解析 ChatModel 配置。
     *
     * <p>优先级：请求传入的 modelCode → rag.chatbot.default-model 配置值 → kb_model 表中 isDefault=1 的 LLM 模型</p>
     *
     * <p>模型信息统一从 kb_model 表管理，查不到时直接报错提示管理员配置。</p>
     *
     * @param modelCode 用户指定的模型 code（可选，为 null 时使用默认逻辑）
     */
    private OpenAiChatModel resolveChatModel(String modelCode) {
        // 确定查找的 modelCode
        String lookupCode = (modelCode != null && !modelCode.isBlank())
            ? modelCode
            : (defaultModelCode != null && !defaultModelCode.isBlank() ? defaultModelCode : null);

        // 从 kb_model 表查找 LLM 模型
        try {
            List<ModelVO> llmModels = modelDomainService.listByType("llm");

            // 1. 按 lookupCode 精确匹配
            if (lookupCode != null) {
                ModelVO matched = llmModels.stream()
                    .filter(m -> lookupCode.equals(m.getModelCode()))
                    .findFirst()
                    .orElse(null);
                if (matched != null) {
                    return buildChatModel(matched);
                }
                log.warn("Chatbot model not found by code={}, falling back to isDefault=1", lookupCode);
            } else {
                log.warn("No modelCode specified and rag.chatbot.default-model is not configured, falling back to isDefault=1");
            }

            // 2. 回退：查找 kb_model 表中 isDefault=1 的 LLM 模型
            ModelVO defaultModel = modelDomainService.getDefaultByType("llm");
            if (defaultModel != null) {
                log.info("Chatbot using default LLM model: code={}", defaultModel.getModelCode());
                return buildChatModel(defaultModel);
            }

            log.warn("No chatbot model found: lookupCode={} not matched, and no isDefault=1 LLM model", lookupCode);
            return null;
        } catch (Exception e) {
            log.error("Failed to resolve chatbot model from kb_model: code={}", lookupCode, e);
            return null;
        }
    }

    private OpenAiChatModel buildChatModel(ModelVO matched) {
        String apiKey = apiKeyResolver.resolve(matched.getApiKeyRef());

        // v2.2: 规范化 baseUrl，剥离用户多填的 /v1 或 completions 后缀，
        // 避免底层客户端再拼 /v1/chat/completions 造成 /v1/v1 → 404。
        String baseUrl = com.airag.framework.config.OpenAiBaseUrlNormalizer.normalize(matched.getApiUrl());
        OpenAIClient openAIClient = OpenAIOkHttpClient.builder()
            .baseUrl(baseUrl)
            .apiKey(apiKey)
            .build();

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
            .model(matched.getModelCode())
            .temperature(0.7);
        if (matched.getMaxTokens() != null) {
            optionsBuilder.maxTokens(matched.getMaxTokens());
        }

        log.debug("Chatbot model resolved: code={} apiUrl={}", matched.getModelCode(), matched.getApiUrl());
        return OpenAiChatModel.builder()
            .openAiClient(openAIClient)
            .options(optionsBuilder.build())
            .build();
    }

    // ── 流式执行 ──

    /**
     * 执行一次对话流式推理（在独立线程中调用）。
     *
     * @param sessionId 会话 ID
     * @param userMessage 当前用户消息
     * @param userId 用户 ID
     * @param modelCode 用户选择的模型 code（可选，为空则使用默认模型）
     * @param emitter SSE 发射器
     */
    public void executeStream(String sessionId, String userMessage, String userId, String modelCode, SseEmitter emitter) {
        try {
            currentUserId.set(userId);
            // 1. 加载会话
            ChatSessionEntity session = sessionRepository.findBySessionId(sessionId);
            if (session == null) {
                sendError(emitter, "会话不存在");
                return;
            }

            // 2. 恢复会话槽位
            SessionScope scope = SessionScope.fromEntity(session);
            sessionScopeHolder.set(scope);
            collectedReferences.set(new ArrayList<>());
            toolCallRoundCounter.set(0);

            // 3. 保存用户消息并记录 messageId 用于后续过滤
            String currentMsgId = UUID.randomUUID().toString();
            saveMessage(sessionId, "user", userMessage, null, currentMsgId);

            // 4. 加载历史消息，排除刚插入的当前用户消息
            List<ChatMessageEntity> history = messageRepository.findRecentMessages(sessionId, maxHistoryMessages);
            history.removeIf(msg -> currentMsgId.equals(msg.getMessageId()));

            // 5. 发送 thinking 事件
            sendSseEvent(emitter, "thinking", Map.of("stage", "analyzing"));

            // 6. 构建 ChatClient（带工具），每次请求动态解析模型配置
            OpenAiChatModel chatModel = resolveChatModel(modelCode);
            if (chatModel == null) {
                sendError(emitter, "Chatbot 模型未配置，请联系管理员在 kb_model 表配置 LLM 模型并设置 rag.chatbot.default-model");
                return;
            }

            ChatClient chatClient = ChatClient.builder(chatModel)
                .defaultToolCallbacks(chatbotTools)
                .build();

            // 7. 召回跨会话长期记忆，注入 System Prompt（失败时自动降级为空）
            String systemPrompt = SYSTEM_PROMPT + userMemoryService.buildMemorySection(userId, userMessage);

            // 构建用户提示（包含历史消息上下文）
            StringBuilder userPrompt = new StringBuilder();
            if (!history.isEmpty()) {
                userPrompt.append("【对话历史】\n");
                for (ChatMessageEntity msg : history) {
                    // 跳过刚插入的当前用户消息（最后一个 seq 最大的 user 消息）
                    String roleLabel = "user".equals(msg.getRole()) ? "用户" : "助手";
                    userPrompt.append(roleLabel).append(": ").append(msg.getContent()).append("\n");
                }
                userPrompt.append("\n【当前问题】\n");
            }
            userPrompt.append(userMessage);

            // 8. 流式调用
            StringBuilder fullResponse = new StringBuilder();

            // 可观测：一个 Agent 请求 = 一个 gen_ai.chat span；工具调用由各 @Tool 独立埋点
            final GenAiSpan agentSpan = observability.start("gen_ai.chat", "CLIENT", null)
                .attr("gen_ai.system", "openai")
                .attr("gen_ai.operation.name", "chat")
                .attr("gen_ai.request.model", modelCode == null || modelCode.isBlank()
                    ? (defaultModelCode == null ? "unknown" : defaultModelCode) : modelCode)
                .attr("rag.span.type", "chatbot_agent")
                .attr("rag.chatbot.session_id", sessionId == null ? "" : String.valueOf(sessionId));
            if (observability.captureContent() && userMessage != null) {
                agentSpan.attr("gen_ai.prompt", userMessage.length() > 2000
                    ? userMessage.substring(0, 2000) : userMessage);
            }

            // G2 异步 trace 续接：把根 span 的 traceId/spanId 经 toolContext 显式下传，
            // 使跨线程执行的 @Tool 方法能重建父子链（ThreadLocal 栈不跨线程）。
            Map<String, Object> toolContext = new LinkedHashMap<>();
            toolContext.put("userId", userId == null ? "" : userId);
            toolContext.put("observability.traceId", agentSpan.getTraceId());
            toolContext.put("observability.parentSpanId", agentSpan.getSpanId());

            chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt.toString())
                .toolContext(toolContext)
                .stream()
                .chatResponse()
                .doOnNext(chunk -> handleChunk(chunk, emitter, fullResponse))
                .doOnComplete(() -> {
                    agentSpan.attr("gen_ai.response.length", fullResponse.length());
                    if (observability.captureContent()) {
                        String answer = fullResponse.toString();
                        agentSpan.attr("gen_ai.completion", answer.length() > 2000
                            ? answer.substring(0, 2000) : answer);
                    }
                    observability.finish(agentSpan);
                    handleComplete(sessionId, fullResponse.toString(), emitter, userId, userMessage, chatModel);
                })
                .doOnError(error -> {
                    observability.fail(agentSpan, "CHATBOT_AGENT_ERROR");
                    handleError(error, emitter);
                })
                .subscribe();

        } catch (Exception e) {
            log.error("ChatbotAgent stream error: sessionId={}", sessionId, e);
            sendError(emitter, "处理请求时发生错误: " + e.getMessage());
        } finally {
            cleanup();
        }
    }

    private void handleChunk(ChatResponse chunk, SseEmitter emitter, StringBuilder fullResponse) {
        try {
            List<Generation> generations = chunk.getResults();
            if (generations == null || generations.isEmpty()) {
                return;
            }

            for (Generation generation : generations) {
                var output = generation.getOutput();

                // 检查是否有工具调用（AssistantMessage 携带 toolCalls）
                if (output instanceof AssistantMessage assistantMsg) {
                    // 处理文本内容
                    String content = assistantMsg.getText();
                    if (content != null && !content.isEmpty()) {
                        fullResponse.append(content);
                        sendSseEvent(emitter, "text", Map.of("delta", content));
                    }
                } else {
                    // 其他类型的输出也转成文本
                    String content = output.getText();
                    if (content != null && !content.isEmpty()) {
                        fullResponse.append(content);
                        sendSseEvent(emitter, "text", Map.of("delta", content));
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Failed to send SSE chunk, client may have disconnected", e);
            throw new RuntimeException("SSE send failed", e);
        }
    }

    private void handleComplete(String sessionId, String fullResponse, SseEmitter emitter,
                                String userId, String userMessage, OpenAiChatModel chatModel) {
        try {
            // 1. 发送引用
            List<SearchHitVO> refs = collectedReferences.get();
            if (refs != null && !refs.isEmpty()) {
                List<Map<String, Object>> refList = new ArrayList<>();
                for (SearchHitVO hit : refs) {
                    Map<String, Object> ref = new LinkedHashMap<>();
                    ref.put("title", hit.getTitle());
                    ref.put("snippet", hit.getSnippet());
                    ref.put("sourceUrl", hit.getSourceUrl());
                    ref.put("score", hit.getScore());
                    refList.add(ref);
                }
                sendSseEvent(emitter, "references", Map.of("hits", refList));
            }

            // 2. 保存助手消息
            String refsJson = null;
            if (refs != null && !refs.isEmpty()) {
                try {
                    refsJson = objectMapper.writeValueAsString(refs);
                } catch (JacksonException e) {
                    log.warn("Failed to serialize references", e);
                }
            }
            saveMessage(sessionId, "assistant", fullResponse, refsJson);

            // 3. 异步抽取长期记忆（不阻塞 SSE 完成事件，失败只记日志）
            userMemoryService.extractAsync(chatModel, userId, sessionId, userMessage, fullResponse);

            // 4. 更新会话消息计数
            sessionRepository.incrementMessageCount(sessionId);

            // 5. 完成
            sendSseEvent(emitter, "done", Map.of("sessionId", sessionId));
            emitter.complete();

        } catch (IOException e) {
            log.warn("Failed to complete SSE stream", e);
        }
    }

    private void handleError(Throwable error, SseEmitter emitter) {
        log.error("Chat stream error", error);
        try {
            sendSseEvent(emitter, "error", Map.of("message", error.getMessage() != null ? error.getMessage() : "未知错误"));
            emitter.complete();
        } catch (IOException e) {
            log.warn("Failed to send error SSE event", e);
        }
    }

    // ── @Tool 方法 ──

    /**
     * G2：为工具方法建立挂靠到 Agent 根 span 的子 span。
     *
     * <p>从 toolContext 读取根 span 的 traceId/parentSpanId（由 prompt 构建处下传），
     * 用显式 parent 建 span 修复跨线程父子链断点；读不到时降级为普通 start（root span），
     * 行为与旧版一致，不影响未开启可观测或独立调用工具的场景。</p>
     */
    private GenAiSpan startToolSpan(String name, String kind, ToolContext toolContext) {
        String traceId = null;
        String parentSpanId = null;
        if (toolContext != null) {
            Object t = toolContext.getContext().get("observability.traceId");
            Object p = toolContext.getContext().get("observability.parentSpanId");
            if (t != null) traceId = String.valueOf(t);
            if (p != null) parentSpanId = String.valueOf(p);
        }
        return observability.startWithParent(name, kind, traceId, parentSpanId);
    }

    /**
     * 在 RAG 知识库中搜索文档内容。
     *
     * <p>复用现有 {@link SearchDomainService#search(SearchRequest)} 检索链路
     * （query rewrite → 多路召回 → RRF 融合 → ReRank 重排序 → 新鲜度衰减）。</p>
     *
     * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §6.2</p>
     */
    @Tool(description = """
        在 RAG 知识库中搜索文档内容。
        传入用户的自然语言查询文本，系统会自动改写查询并进行向量+关键词混合检索。
        如果用户没有指定知识库，kbIds 可以为空，此时搜索用户有权限访问的所有知识库。
        topK 默认为 8，范围 1-20。
        返回的每个结果包含：文档标题、内容片段、所属知识库、相关度分数。
        """)
    public List<SearchHitVO> searchKnowledgeBase(
        @ToolParam(description = "用户的自然语言查询文本（将自动改写）") String query,
        @ToolParam(description = "知识库 ID 列表，可以为 null 或空数组表示搜索全部可访问的知识库", required = false) List<Long> kbIds,
        @ToolParam(description = "返回结果数量，默认 8，最大 20", required = false) Integer topK,
        ToolContext toolContext) {

        // 检查工具调用轮次上限
        if (checkToolCallLimitExceeded()) {
            return Collections.emptyList();
        }

        // 从会话槽位补充 kbIds
        SessionScope scope = sessionScopeHolder.get();
        if ((kbIds == null || kbIds.isEmpty()) && scope != null && scope.getKbIds() != null) {
            kbIds = scope.getKbIds();
        }

        SearchRequest request = new SearchRequest();
        request.setQuery(query);
        request.setKnowledgeBaseIds(kbIds);
        request.setLimit(topK != null ? Math.min(topK, 20) : 8);

        // 敏感知识隔离
        applySensitivityFilter(request);

        GenAiSpan span = startToolSpan("rag.tool.search_knowledge_base", "INTERNAL", toolContext)
            .attr("gen_ai.operation.name", "tool")
            .attr("rag.tool.name", "search_knowledge_base");
        try {
            SearchResponse response = searchDomainService.search(request);
            List<SearchHitVO> hits = response.getHits();
            if (hits == null) {
                hits = Collections.emptyList();
            }

            // 收集引用
            collectedReferences.set(hits);

            span.attr("rag.tool.result_count", hits.size());
            log.info("searchKnowledgeBase: query={} kbIds={} topK={} results={}",
                query, kbIds, topK, hits.size());
            observability.finish(span);
            return hits;
        } catch (RuntimeException e) {
            observability.fail(span, "TOOL_SEARCH_KB_ERROR");
            throw e;
        }
    }

    /**
     * 检索 RAG 平台自身的帮助文档。
     *
     * <p>在指定的"系统帮助"知识库中搜索帮助内容。</p>
     *
     * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §6.3</p>
     */
    @Tool(description = """
        检索 RAG 平台自身的帮助文档和使用指南。
        帮助文档涵盖：平台接入、接口文档、参数配置、故障排查、权限管理等内容。
        topic 为帮助主题的关键词，如"HTTP API接入"、"MCP协议"、"embedding配置"。
        """)
    public String getHelpDocument(
        @ToolParam(description = "帮助主题关键词，如'API接入'、'模型配置'、'故障排查'") String topic,
        ToolContext toolContext) {

        if (checkToolCallLimitExceeded()) {
            return maxToolCallRoundsExceededMessage();
        }

        if (helpKbId == null) {
            return "系统帮助知识库未配置，请联系管理员设置 rag.chatbot.help-kb-id。";
        }

        SearchRequest request = new SearchRequest();
        request.setQuery(topic);
        request.setKnowledgeBaseIds(List.of(helpKbId));
        request.setLimit(5);

        // 敏感知识隔离
        applySensitivityFilter(request);

        GenAiSpan span = startToolSpan("rag.tool.get_help_document", "INTERNAL", toolContext)
            .attr("gen_ai.operation.name", "tool")
            .attr("rag.tool.name", "get_help_document");
        try {
            SearchResponse response = searchDomainService.search(request);
            List<SearchHitVO> hits = response.getHits();

            if (hits == null || hits.isEmpty()) {
                observability.finish(span);
                return "未找到相关帮助文档。建议联系 RAG 平台管理员获取帮助。";
            }

            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < hits.size(); i++) {
                SearchHitVO hit = hits.get(i);
                sb.append("[").append(i + 1).append("] ")
                  .append(hit.getTitle()).append("\n")
                  .append(hit.getSnippet()).append("\n\n");
            }
            span.attr("rag.tool.result_count", hits.size());
            observability.finish(span);
            return sb.toString();
        } catch (Exception e) {
            observability.fail(span, "TOOL_HELP_DOC_ERROR");
            log.warn("getHelpDocument failed: topic={}", topic, e);
            return "检索帮助文档失败: " + e.getMessage();
        }
    }

    /**
     * 更新当前会话的搜索范围槽位。
     *
     * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §6.4</p>
     */
    @Tool(description = """
        更新当前会话的搜索范围槽位。
        当用户没有明确指定要查询的知识库、主题或搜索类型时，Agent 应该：
        1. 先与用户发起友好的追问，询问聚焦哪个知识库或主题
        2. 用户补充信息后，调用此工具更新槽位
        3. 后续搜索工具会自动使用这些槽位过滤
        """)
    public String narrowSearchScope(
        @ToolParam(description = "知识库 ID 列表", required = false) List<Long> kbIds,
        @ToolParam(description = "用户关注的主题/产品/团队名称", required = false) String topic,
        @ToolParam(description = "搜索类型：kb_qa（知识库问答）或 help（系统帮助）", required = false) String searchType,
        ToolContext toolContext) {

        if (checkToolCallLimitExceeded()) {
            return maxToolCallRoundsExceededMessage();
        }

        SessionScope scope = sessionScopeHolder.get();
        if (scope == null) {
            scope = new SessionScope();
            sessionScopeHolder.set(scope);
        }

        GenAiSpan span = startToolSpan("rag.tool.narrow_search_scope", "INTERNAL", toolContext)
            .attr("gen_ai.operation.name", "tool")
            .attr("rag.tool.name", "narrow_search_scope");
        if (kbIds != null && !kbIds.isEmpty()) {
            scope.setKbIds(kbIds);
        }
        if (topic != null && !topic.isBlank()) {
            scope.setTopic(topic);
        }
        if (searchType != null && !searchType.isBlank()) {
            scope.setSearchType(searchType);
        }
        observability.finish(span);

        return "已更新搜索范围："
            + "知识库=" + (kbIds != null ? kbIds.size() + "个" : "不变")
            + ", 主题=" + (topic != null ? topic : "不变")
            + ", 类型=" + (searchType != null ? searchType : "不变");
    }

    /**
     * 联网搜索实时信息（Tavily）。
     *
     * <p>返回标题、摘要和来源链接，供 LLM 回答知识库之外的时效性问题。
     * API Key 未配置或服务异常时返回可读提示，不阻断对话。</p>
     */
    @Tool(description = """
        联网搜索互联网上的实时信息，返回每条结果的标题、摘要和来源链接。
        当用户询问知识库之外的内容时使用，例如：最新新闻、实时数据、某个外部事件或人物的近况、
        今天/今年发生的实事、知识库未收录的外部知识。
        纯知识库问答和 RAG 平台使用问题不要使用此工具，请用 search_knowledge_base 或 get_help_document。
        """)
    public String searchWeb(
        @ToolParam(description = "联网搜索的关键词或自然语言问题") String query,
        ToolContext toolContext) {

        if (checkToolCallLimitExceeded()) {
            return maxToolCallRoundsExceededMessage();
        }
        Object uid = toolContext != null ? toolContext.getContext().get("userId") : null;
        String userId = uid == null ? (currentUserId.get() == null ? "" : currentUserId.get()) : String.valueOf(uid);
        GenAiSpan span = startToolSpan("rag.tool.search_web", "CLIENT", toolContext)
            .attr("gen_ai.operation.name", "tool")
            .attr("rag.tool.name", "search_web");
        try {
            String result = webSearchFacade.search(userId, query);
            span.attr("rag.tool.result_length", result == null ? 0 : result.length());
            log.info("searchWeb: userId={} query={} length={}", userId, query, result == null ? 0 : result.length());
            observability.finish(span);
            return result == null ? "联网搜索无返回内容。" : result;
        } catch (RuntimeException e) {
            observability.fail(span, "TOOL_WEB_SEARCH_ERROR");
            throw e;
        }
    }

    // ── SSE 辅助方法 ──

    private void sendSseEvent(SseEmitter emitter, String eventName, Object data) throws IOException {
        String json = objectMapper.writeValueAsString(data);
        emitter.send(SseEmitter.event()
            .name(eventName)
            .data(json));
    }

    private void sendError(SseEmitter emitter, String message) {
        try {
            sendSseEvent(emitter, "error", Map.of("message", message));
            emitter.complete();
        } catch (IOException e) {
            log.warn("Failed to send error SSE event", e);
        }
    }

    // ── 持久化辅助 ──

    private void saveMessage(String sessionId, String role, String content, String referencesJson) {
        saveMessage(sessionId, role, content, referencesJson, null);
    }

    private void saveMessage(String sessionId, String role, String content, String referencesJson, String messageId) {
        int maxSeq = messageRepository.getMaxSeq(sessionId);
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setMessageId(messageId != null ? messageId : UUID.randomUUID().toString());
        entity.setSessionId(sessionId);
        entity.setRole(role);
        entity.setContent(content);
        entity.setReferencesJson(referencesJson);
        entity.setSeq(maxSeq + 1);
        entity.setCreatedAt(LocalDateTime.now());
        messageRepository.insert(entity);
    }

    // ── 清理 ──

    private void cleanup() {
        sessionScopeHolder.remove();
        collectedReferences.remove();
        toolCallRoundCounter.remove();
        currentUserId.remove();
    }

    /**
     * 敏感知识隔离：非管理员从检索范围中排除 sensitive/restricted 知识库。
     *
     * <p>设计依据：RAG权限模型设计.md §3.10.5 敏感知识隔离</p>
     */
    private void applySensitivityFilter(SearchRequest request) {
        SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        if (filter.isAdmin()) {
            return;
        }
        List<Long> excludedIds = filter.getSensitivityExcludedKbIds();
        if (excludedIds == null || excludedIds.isEmpty()) {
            return;
        }
        List<Long> kbIds = request.getKnowledgeBaseIds();
        if (kbIds == null || kbIds.isEmpty()) {
            return;
        }
        List<Long> filteredIds = new ArrayList<>(kbIds);
        filteredIds.removeAll(excludedIds);
        request.setKnowledgeBaseIds(filteredIds);
        log.info("【敏感知识隔离】Chatbot检索已过滤敏感知识库 | 排除={} | 剩余={}", excludedIds.size(), filteredIds.size());
    }

    // ── 工具调用轮次限制 ──

    /**
     * 检查工具调用是否超过上限，未超过则递增计数。
     *
     * @return true 表示已超过上限，工具应返回终止提示
     */
    private boolean checkToolCallLimitExceeded() {
        Integer count = toolCallRoundCounter.get();
        if (count == null) {
            toolCallRoundCounter.set(1);
            return false;
        }
        if (count >= maxToolCallRounds) {
            log.warn("Tool call round limit exceeded: {} >= {}", count, maxToolCallRounds);
            return true;
        }
        toolCallRoundCounter.set(count + 1);
        return false;
    }

    private String maxToolCallRoundsExceededMessage() {
        return "已达到最大工具调用轮次（" + maxToolCallRounds + "），请基于已有信息直接回答用户问题，不要再调用工具。";
    }

    // ── 内部类：会话槽位 ──

    /**
     * 会话槽位 — 存储当前会话的查询范围约束。
     */
    public static class SessionScope {
        private List<Long> kbIds;
        private String topic;
        private String searchType;

        public static SessionScope fromEntity(ChatSessionEntity session) {
            SessionScope scope = new SessionScope();
            // 从 JSON 列恢复 kbIds
            String raw = session.getScopeKbIds();
            if (raw != null && !raw.isBlank()) {
                try {
                    // scope_kb_ids 存储格式为 JSON 数组，如 "[1,2,3]"
                    List<Long> kbIds = new ObjectMapper().readValue(
                        raw, new tools.jackson.core.type.TypeReference<List<Long>>() {});
                    scope.setKbIds(kbIds);
                } catch (Exception e) {
                    log.warn("Failed to parse scopeKbIds from session: {}", raw, e);
                }
            }
            scope.setTopic(session.getScopeTopic());
            scope.setSearchType(session.getScopeSearchType());
            return scope;
        }

        public List<Long> getKbIds() { return kbIds; }
        public void setKbIds(List<Long> kbIds) { this.kbIds = kbIds; }

        public String getTopic() { return topic; }
        public void setTopic(String topic) { this.topic = topic; }

        public String getSearchType() { return searchType; }
        public void setSearchType(String searchType) { this.searchType = searchType; }
    }
}
