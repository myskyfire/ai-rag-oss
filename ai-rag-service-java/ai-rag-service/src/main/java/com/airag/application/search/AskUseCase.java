package com.airag.application.search;

import cn.hutool.json.JSONUtil;
import com.airag.application.prompt.PromptLifecycleService;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.domain.resilience.ResilienceCircuitBreaker;
import com.airag.domain.resilience.ResilienceRegistry;
import org.springframework.ai.content.Media;
import com.airag.domain.search.dto.AskCommand;
import com.airag.domain.search.dto.ImageInput;
import com.airag.domain.search.dto.SearchOverrides;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.service.SearchDomainService;
import com.airag.domain.search.service.LlmCostProperties;
import com.airag.domain.search.vo.AnswerCitationVO;
import com.airag.domain.search.vo.AskResponse;
import com.airag.domain.search.vo.EvidenceConflictVO;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.framework.config.OpenAiBaseUrlNormalizer;
import com.airag.infrastructure.entity.AnswerDiagnosticSnapshotEntity;
import com.airag.infrastructure.entity.AnswerProvenanceEntity;
import com.airag.infrastructure.entity.AnswerProvenanceSourceEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.gateway.ImageUrlBackfillService;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.observability.AgentObservability;
import com.airag.infrastructure.observability.GenAiSpan;
import com.airag.infrastructure.repository.AnswerProvenanceRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 问答用例（检索 + LLM 生成）。
 *
 * <p>设计依据：{@code RAG检索与问答链路详细设计文档.md}</p>
 *
 * <p>v2.0：LLM 调用从 Python 侧迁移到 Java 侧（Spring AI OpenAiChatModel），
 * 减少一次跨服务 HTTP 往返，与 {@code ChatbotAgent} 使用一致的模型解析模式。</p>
 */
@Component
public class AskUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(AskUseCase.class);

    /** Graph-to-Text 开关：将 query 命中的局部子图序列化后注入 LLM prompt，默认关闭 */
    @org.springframework.beans.factory.annotation.Value("${rag.search.enable-graph-context:false}")
    private boolean enableGraphContext;

    /** 受控引用提示与响应字段开关；默认关闭以保持既有答案格式行为。 */
    @org.springframework.beans.factory.annotation.Value("${rag.answer.citations-enabled:false}")
    private boolean answerCitationsEnabled;

    /** 问答链默认上下文窗口：1=同节展开（带小节标题）或相邻分块回退（无标题），0=关闭。 */
    @org.springframework.beans.factory.annotation.Value("${rag.answer.context-window-default:1}")
    private int defaultContextWindow = 1;

    /** 送入 LLM 的上下文 token 预算（估算值，中文≈1 token/字），默认 6000。 */
    @org.springframework.beans.factory.annotation.Value("${rag.answer.context-token-budget:6000}")
    private int contextTokenBudget = 6000;

    /** 单一文档在上下文中最多占几条，默认 3，避免长文档霸占证据位。 */
    @org.springframework.beans.factory.annotation.Value("${rag.answer.context-max-per-item:3}")
    private int contextMaxPerItem = 3;

    /** 上下文窗口展开后的重叠片段去重开关，默认开启。 */
    @org.springframework.beans.factory.annotation.Value("${rag.answer.context-overlap-dedup-enabled:true}")
    private boolean contextOverlapDedupEnabled = true;

    @org.springframework.beans.factory.annotation.Value("${rag.prompt.lifecycle-enabled:false}")
    private boolean promptLifecycleEnabled;

    /** G4 缓存可观测：默认关闭，开启后在 LLM span 与 log_query 记录 call_purpose/缓存状态/前缀指纹。 */
    @org.springframework.beans.factory.annotation.Value("${rag.observability.cache-telemetry-enabled:false}")
    private boolean cacheTelemetryEnabled;

    private final SearchDomainService searchDomainService;
    private final QueryLogRepository queryLogRepository;
    private final AnswerProvenanceRepository answerProvenanceRepository;
    private final PromptLifecycleService promptLifecycleService;
    private final ModelDomainService modelDomainService;
    private final KnowledgeBaseDomainService knowledgeBaseDomainService;
    private final ApiKeyResolver apiKeyResolver;
    private final SearchPermissionFilterService permissionFilterService;
    private final LlmCostProperties llmCostProperties;
    private final ImageUrlBackfillService imageUrlBackfillService;
    private final AgentObservability observability;

    /** 平台试用额度：可选注入，缺失时跳过限额校验与用量记录，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.quota.TrialQuotaUseCase trialQuotaUseCase;

    /** 平台试用用量仓储：可选注入，用于记录 trial 模型 token 消耗。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.infrastructure.repository.TrialUsageRepository trialUsageRepository;

    /** 模型仓储：用于落库时判断问答模型是否为平台试用来源。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.infrastructure.repository.ModelRepository trialModelRepository;

    /** FAQ 优先匹配（口径层）。可选注入，缺失时跳过 FAQ 增强，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.faq.FaqMatchService faqMatchService;

    /** 资源级 ACL 过滤：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemAclFilter itemAclFilter;

    /** 源端文档级 ACL 过滤（P3，fail-closed）：可选注入，缺失时跳过。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SourceAclFilter sourceAclFilter;

    /** 文档级密级强制过滤（v2.2）：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemClassificationFilter classificationFilter;

    /** 问答入口提示词注入护栏：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PromptInjectionGuard promptInjectionGuard;

    /** 确定性拒答策略：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AnswerRefusalPolicy refusalPolicy;

    /** 答案级可信度评分：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AnswerConfidenceScorer confidenceScorer;

    /** 开放式证据冲突检测与标注：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EvidenceConflictDetector evidenceConflictDetector;

    /** 多轮上下文服务：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AskConversationService conversationService;

    /** 熔断器注册中心：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ResilienceRegistry resilienceRegistry;

    /** 多模态图片输入（P2-15）：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MultimodalImageSupport multimodalImageSupport;

    /** 查询侧图片 OCR（图文问答模式2）：可选注入，缺失时跳过 OCR 增强。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PythonServiceGateway pythonServiceGateway;

    /** 答案人工审核（P2-16）：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.review.AnswerReviewUseCase answerReviewUseCase;

    /** §12 统一意图路由：field 注入，缺失时跳过，保持既有构造签名与单测兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private IntentRoutingService intentRoutingService;

    /** 审批发布态过滤（P1-7）：可选注入，缺失时跳过，保持向后兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SearchItemReviewFilter itemReviewFilter;

    /** 答案输出脱敏：可选注入，缺失时跳过，保持既有构造签名与单测兼容。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.domain.search.service.OutputDesensitizer outputDesensitizer;

    public AskUseCase(SearchDomainService searchDomainService,
                      QueryLogRepository queryLogRepository,
                      AnswerProvenanceRepository answerProvenanceRepository,
                      PromptLifecycleService promptLifecycleService,
                      ModelDomainService modelDomainService,
                      KnowledgeBaseDomainService knowledgeBaseDomainService,
                      ApiKeyResolver apiKeyResolver,
                      SearchPermissionFilterService permissionFilterService,
                      LlmCostProperties llmCostProperties,
                      ImageUrlBackfillService imageUrlBackfillService,
                      AgentObservability observability) {
        this.searchDomainService = searchDomainService;
        this.queryLogRepository = queryLogRepository;
        this.answerProvenanceRepository = answerProvenanceRepository;
        this.promptLifecycleService = promptLifecycleService;
        this.modelDomainService = modelDomainService;
        this.knowledgeBaseDomainService = knowledgeBaseDomainService;
        this.apiKeyResolver = apiKeyResolver;
        this.permissionFilterService = permissionFilterService;
        this.llmCostProperties = llmCostProperties;
        this.imageUrlBackfillService = imageUrlBackfillService;
        this.observability = observability;
    }

    public AskResponse ask(AskCommand command) {
        long startMs = System.currentTimeMillis();
        // 0a. 图文问答：规范化空问题 + 查询侧 OCR 前置。
        //     query 允许为空（只传图）；OCR 文字写回 command.query，使其同时经过护栏、检索与 LLM。
        boolean imageOnlyMode = isImageOnlyMode(command);
        applyQueryOcr(command);
        if (command.getQuery() == null) {
            command.setQuery("");
        }
        // 0. 提示词注入护栏：命中则拒绝，不进入检索与 LLM
        //     OCR 文字属于不可信输入，随 query 一起过护栏。
        if (promptInjectionGuard != null) {
            PromptInjectionGuard.Result guardResult = promptInjectionGuard.check(command.getQuery());
            if (guardResult.rejected()) {
                AskResponse rejected = new AskResponse(promptInjectionGuard.rejectionMessage(guardResult),
                                                       Collections.emptyList(), Collections.emptyList());
                rejected.setAnswerSource("rejected_by_guardrail");
                rejected.setLlmSuccess(false);
                rejected.setErrorMessage(guardResult.reason());
                return rejected;
            }
        }
        // 1. Build search request using kbIds and topK from ask command
        SearchRequest searchRequest = new SearchRequest();
        searchRequest.setQuery(command.getQuery());
        searchRequest.setKnowledgeBaseIds(command.getKbIds());
        int topK = command.getTopK() != null ? command.getTopK() : 8;
        searchRequest.setLimit(Math.min(topK, 20));

        // 2. Apply search overrides if provided (non-null fields only)
        applySearchOverrides(searchRequest, command.getSearchOverrides());
        applyDefaultContextWindow(searchRequest, command);

        // 3. 知识库访问授权：收敛到当前用户可见范围（public + member + owned - sensitive）
        applyAuthorizationFilter(searchRequest);

        // 3.5 §12 意图路由：判档在检索之前；chat 跳过召回、web 走联网、kb 原链路。
        //     服务缺失/开关关闭时 applied=false，行为与既有完全一致。
        IntentRoutingService.Decision intentDecision = intentRoutingService != null
            ? intentRoutingService.resolve(searchRequest) : null;
        boolean intentApplied = intentDecision != null && intentDecision.isApplied();
        boolean chatMode = intentApplied
            && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.CHAT;
        // 图文问答模式1（image_only）：只看图不查库，强制走 chatMode 语义（跳过检索）。
        // 此时 OCR 文字仍保留在 query 中作为 LLM 上下文，但不触发知识库召回。
        if (imageOnlyMode) {
            chatMode = true;
        }
        boolean webMode = !imageOnlyMode && intentApplied
            && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.WEB;

        // 4. Run search chain (rewrite + retrieve + rerank)
        List<SearchHitVO> hits;
        if (chatMode) {
            // 纯聊天：不做任何检索，LLM 用通用知识回答
            hits = Collections.emptyList();
        } else if (webMode) {
            java.util.List<SearchHitVO> webHits = intentRoutingService.searchWeb(command.getQuery());
            if (webHits.isEmpty()) {
                LOGGER.warn("【意图路由】web 档无结果，回退 kb 档 | query={}", command.getQuery());
                searchRequest.setIntent(com.airag.domain.search.vo.SearchIntent.KB.value());
                hits = searchDomainService.search(searchRequest).getHits();
                webMode = false;
            } else {
                hits = webHits;
            }
        } else {
            hits = searchDomainService.search(searchRequest).getHits();
        }
        imageUrlBackfillService.backfill(hits);
        if (hits == null) {
            hits = Collections.emptyList();
        }
        // 4.5 资源级 ACL：显式 deny 的文档不得进入 LLM 上下文、引用与证据链
        //     web 命中 itemId 为 web:N（无法解析为资源 ID），过滤器按既有口径保留
        hits = applyItemAcl(hits);

        // 5. If needSearchOnly, return without LLM
        if (Boolean.TRUE.equals(command.getNeedSearchOnly())) {
            AskResponse response = new AskResponse("", hits, hits);
            response.setQueryLogId(saveAskLog(command, hits, null, null, null, startMs));
            return response;
        }

        // 5.5 FAQ 直接回答：标准问精确命中且分数达 KB 配置阈值时，直接用标准答案回答（跳过 LLM）
        com.airag.application.faq.FaqMatchService.FaqMatch faqDirect = resolveFaqDirectMatch(command);
        if (faqDirect != null) {
            return buildFaqDirectResponse(command, faqDirect, hits, startMs);
        }

        // 5.6 确定性拒答：top-1 分数低于阈值时直接拒答，不调 LLM（FAQ 直答已先行返回，不受影响）
        if (refusalPolicy != null) {
            AnswerRefusalPolicy.Decision decision = refusalPolicy.decide(hits);
            if (decision.refuse()) {
                AskResponse refused = new AskResponse(decision.message(), hits, hits);
                refused.setAnswerSource("refused");
                refused.setLlmSuccess(false);
                refused.setQueryLogId(saveAskLog(command, hits, null, null, null, startMs));
                return refused;
            }
        }

        // 6. 内容去重 + 上下文装配（重叠去重 / 按文档限流 / token 预算）+ FAQ 优先
        List<SearchHitVO> contextHits = buildContextHits(hits, command);

        // 7. Resolve LLM model and generate answer (Java-side, no Python hop)
        String answer = "";
        Usage usage = null;
        String resolvedModelCode = null;
        String promptPrefixFp = null; // G4 缓存可观测：提示词前缀指纹（仅开启时可算）
        // v2.2: LLM 失败不再静默吞掉——记录原因随响应返回，前端必须提示用户。
        String llmError = null;
        List<EvidenceConflictVO> detectedConflicts = Collections.emptyList();
        GenAiSpan llmSpan = observability.start("gen_ai.chat", "CLIENT", null);
        try {
            ResolvedChatModel resolved = resolveChatModel(command.getKbIds());
            OpenAiChatModel chatModel = resolved != null ? resolved.chatModel() : null;
            resolvedModelCode = resolved != null ? resolved.modelCode() : null;
            llmSpan.attr("gen_ai.system", "openai")
                .attr("gen_ai.operation.name", "chat")
                .attr("gen_ai.request.model", resolvedModelCode == null ? "unknown" : resolvedModelCode)
                .attr("rag.span.type", "ask");
            // G4 缓存可观测：call_purpose + 前缀指纹。缓存状态取决于模型协议是否上报
            // cache token；Spring AI Usage 标准字段不含缓存命中，故记为 unreported（不臆测）。
            if (cacheTelemetryEnabled) {
                llmSpan.attr("rag.cache.call_purpose", "answer")
                    .attr("rag.cache.status", "unreported");
            }
            if (observability.captureContent() && command.getQuery() != null) {
                llmSpan.attr("gen_ai.prompt", truncate(command.getQuery(), 2000));
            }
            if (chatModel != null) {
                // Graph-to-Text（可选开关）：命中实体时注入局部子图自然语言描述。
                // 必须复用已完成敏感知识隔离过滤后的 KB 范围，避免图谱内容越权泄露。
                String graphText = isGraphContextEnabled(command.getKbIds())
                        ? searchDomainService.buildGraphContextText(command.getQuery(), searchRequest.getKnowledgeBaseIds())
                        : "";
                // P1-5: 多轮历史（归属校验失败时返回 null，按单轮处理，不泄露他人对话）
                String historyText = resolveHistory(command);
                if (historyText == null) {
                    historyText = ""; // 归属不符：不注入，继续单轮（写入也会被服务拒绝）
                }
                String fallbackPrompt = buildAskPrompt(command.getQuery(), contextHits, graphText, historyText, chatMode);
                // 可选精检层：独立轻量 LLM 复核证据矛盾；默认关闭、fail-open，不改变成本结构。
                if (evidenceConflictDetector != null && !chatMode) {
                    detectedConflicts = evidenceConflictDetector.detect(
                            command.getQuery(), contextHits, chatModel, answerCitationsEnabled);
                }
                String prompt = fallbackPrompt;
                if (promptLifecycleEnabled && command.getKbIds() != null && !command.getKbIds().isEmpty()) {
                    java.util.Map<String, String> variables = new java.util.LinkedHashMap<>();
                    variables.put("query", command.getQuery() == null ? "" : command.getQuery());
                    variables.put("contexts", buildContextText(contextHits));
                    variables.put("graph_context", graphText);
                    variables.put("conversation_history", historyText == null ? "" : historyText);
                    variables.put("citation_instructions", answerCitationsEnabled ? "Use only supplied [S#] markers." : "");
                    variables.put("locale", "zh-CN");
                    prompt = promptLifecycleService.resolve(command.getKbIds().get(0), variables, fallbackPrompt);
                }
                LOGGER.info("【LLM问答】调用LLM生成 | query={} | contextChunks={} | graphTextLen={}",
                    command.getQuery() != null ? command.getQuery().substring(0, Math.min(command.getQuery().length(), 60)) : "",
                    contextHits.size(), graphText.length());
                if (cacheTelemetryEnabled) {
                    promptPrefixFp = promptPrefixFingerprint(prompt);
                    llmSpan.attr("rag.cache.prompt_prefix_fp", promptPrefixFp);
                }
                ChatClient chatClient = ChatClient.builder(chatModel).build();
                // P2-15: 图片提问——有图片且开启多模态时，构造带 media 的 user message（支持多图）
                if (evidenceConflictDetector != null && !chatMode) {
                    String conflictHint = evidenceConflictDetector.detectedConflictInstruction(detectedConflicts);
                    if (conflictHint != null && !conflictHint.isEmpty()) {
                        prompt = prompt + conflictHint;
                    }
                }
                final List<Media> imageMedias = resolveImageMedias(command);
                final Media[] imageMediaArray = imageMedias.toArray(new Media[0]);
                final String finalPrompt = prompt;
                // v2.3: 单次调用同时取答案与 usage。
                // Spring AI 中 content() 与 chatResponse() 各自会发起一次独立 LLM 请求，
                // 原实现两者都调 = 每次问答实际计费/请求两次，且 answer 来自第一次、usage 来自第二次。
                // 改为只调 chatResponse() 一次，答案从同一响应里提取，usage 也取自它。
                // P2-9: LLM 调用走熔断器；熔断打开时抛 CircuitOpenException。
                // 主备切换：主模型异常/熔断且配置了可用备用时，用备用模型重试一次。
                ResilienceCircuitBreaker llmBreaker = resilienceRegistry != null
                    ? resilienceRegistry.get(ResilienceRegistry.LLM) : null;
                FailoverResult failover = invokeChatWithFailover(
                        chatClient, llmBreaker, resolved, imageMediaArray, finalPrompt, llmSpan);
                ChatResponse chatResponse = failover.response();
                resolvedModelCode = failover.modelCode();
                if (chatResponse != null) {
                    usage = chatResponse.getMetadata() != null ? chatResponse.getMetadata().getUsage() : null;
                    if (chatResponse.getResult() != null && chatResponse.getResult().getOutput() != null) {
                        answer = chatResponse.getResult().getOutput().getText();
                    }
                }
                if (usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
                    llmSpan.attr("gen_ai.usage.input_tokens", usage.getPromptTokens())
                        .attr("gen_ai.usage.output_tokens", usage.getCompletionTokens())
                        .attr("gen_ai.response.model", resolvedModelCode == null ? "unknown" : resolvedModelCode);
                    LOGGER.info("【LLM问答】usage | model={} | promptTokens={} | completionTokens={} | totalTokens={}",
                        resolvedModelCode, usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
                }
                if (answer == null) {
                    answer = "";
                }
                if (observability.captureContent()) {
                    llmSpan.attr("gen_ai.completion", truncate(answer, 2000));
                }
                llmSpan.attr("gen_ai.response.length", answer.length());
                LOGGER.info("【LLM问答】生成完成 | answerLength={}", answer.length());
            } else {
                llmError = "未配置可用的 LLM 模型，请在模型管理页配置并设为默认（或在知识库中指定 llmModel）";
                LOGGER.warn("【LLM问答】模型未配置，返回空答案");
            }
        } catch (Exception e) {
            llmError = (e instanceof ResilienceCircuitBreaker.CircuitOpenException)
                ? "LLM 服务当前不可用（已触发熔断保护），请稍后重试。"
                : (e instanceof IllegalArgumentException)
                    ? "图片输入无效：" + e.getMessage()
                    : friendlyLlmError(e);
            LOGGER.warn("LLM ask failed, returning empty answer | reason={}", llmError, e);
        } finally {
            if (llmError == null) {
                observability.finish(llmSpan);
            } else {
                observability.fail(llmSpan, classifyLlmError(llmError));
            }
        }

        // 8. Build references from context hits (if needed)
        List<SearchHitVO> references = Boolean.FALSE.equals(command.getNeedReferences())
            ? Collections.<SearchHitVO>emptyList()
            : contextHits;

        AskResponse response = new AskResponse(answer, references, hits);
        // §12 意图回显：便于 A/B 与线上定位；chat 档标记 answerSource
        if (intentApplied && intentDecision != null) {
            response.setIntent(intentDecision.getIntent().value());
            if (chatMode) {
                response.setAnswerSource("chat");
            } else if (webMode) {
                response.setAnswerSource("web");
            }
        }
        // v2.2: 显式回传 LLM 生成状态，避免"答案空但界面无提示"被误认为检索模式。
        response.setLlmSuccess(llmError == null);
        response.setErrorMessage(llmError);
        applyConfidence(response, answer, contextHits);
        applyConflictAnnotations(response, answer, detectedConflicts);
        // P1-5: 记录本轮问答到会话历史（仅开启多轮且传了 conversationId 时生效）
        appendHistory(command, command.getQuery(), answer);
        if (answerCitationsEnabled) {
            populateGrounding(response, answer, contextHits);
        } else {
            response.setGroundingStatus("disabled");
            response.setCitations(Collections.emptyList());
            response.setCitationCoverage(0d);
            response.setProvenanceAvailable(false);
        }
        Long queryLogId = saveAskLog(command, hits, answer, usage, resolvedModelCode, startMs, promptPrefixFp);
        response.setQueryLogId(queryLogId);
        // v2.3: 模型名与 usage 解耦——部分 OpenAI 兼容网关不返回 usage，
        // 但问答已成功，仍应让用户看到实际使用的模型。
        if (resolvedModelCode != null) {
            response.setLlmModel(resolvedModelCode);
        }
        if (usage != null && usage.getTotalTokens() != null) {
            response.setPromptTokens(usage.getPromptTokens());
            response.setCompletionTokens(usage.getCompletionTokens());
            response.setTotalTokens(usage.getTotalTokens());
            try {
                response.setCostEstimate(llmCostProperties.estimateCost(resolvedModelCode,
                    usage.getPromptTokens() != null ? usage.getPromptTokens() : 0,
                    usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0));
            } catch (Exception ignore) {
                // 单价未配置时 cost 为 null，仅返回 token 数
            }
        }
        if (answerCitationsEnabled && queryLogId != null) {
            response.setProvenanceAvailable(persistProvenance(queryLogId, command, contextHits, response));
        }
        // P2-16: 答案人工审核（默认关闭）。开启后答案先入队，响应不返回正文。
        applyAnswerReview(response, command, queryLogId);
        applyOutputDesensitization(response);
        return response;
    }

    /** 答案人工审核：入队并把响应正文替换为占位提示（仅 LLM 成功生成、非 FAQ 直答时）。 */
    private void applyAnswerReview(AskResponse response, AskCommand command, Long queryLogId) {
        if (answerReviewUseCase == null || !answerReviewUseCase.isEnabled()) {
            return;
        }
        if (response.getAnswer() == null || response.getAnswer().isBlank()
                || Boolean.FALSE.equals(response.getLlmSuccess())
                || "faq_direct".equals(response.getAnswerSource())) {
            return;
        }
        try {
            String realAnswer = response.getAnswer();
            Long kbId = command.getKbIds() != null && !command.getKbIds().isEmpty()
                ? command.getKbIds().get(0) : null;
            answerReviewUseCase.submit(queryLogId, TraceIdHolder.getOrCreate(), PermissionHelper.getCurrentUserId(),
                kbId, command.getQuery(), realAnswer);
            response.setAnswer("答案已生成，正在人工审核中，请稍后通过审核结果查看。");
            response.setAnswerSource("pending_review");
        } catch (RuntimeException e) {
            LOGGER.warn("【答案审核】入队失败，按既有行为返回答案 | reason={}", e.getMessage());
        }
    }

    // ── SSE 流式问答（ask_stream）──

    /**
     * 流式问答：检索与 prompt 组装逻辑与 {@link #ask} 一致，LLM 生成改为 SSE 增量推送。
     *
     * <p>事件类型（对标 §5.8 Chatbot SSE 规范）：</p>
     * <ul>
     *   <li>text — {@code {delta}} 增量答案片段</li>
     *   <li>references — {@code {hits:[...]}} 引用上下文（完整生成后、done 之前推送一次）</li>
     *   <li>done — {@code {queryLogId, usage:{promptTokens,completionTokens,totalTokens,costEstimate,llmModel}}}</li>
     *   <li>error — {@code {message}}</li>
     * </ul>
     *
     * <p>注意：本方法含阻塞检索与 Reactor 订阅，须在后台线程调用（Controller 负责线程池）。
     * usage 取自流式最后一个 chunk 携带的聚合 usage（OpenAI 兼容接口约定）。</p>
     */
    public void askStream(AskCommand command, SseEmitter emitter) {
        long startMs = System.currentTimeMillis();
        List<SearchHitVO> contextHits = Collections.emptyList();
        String resolvedModelCode = null;
        // 0a. 图文问答：与 ask() 同口径——规范化空问题 + 查询侧 OCR 前置
        boolean imageOnlyMode = isImageOnlyMode(command);
        applyQueryOcr(command);
        if (command.getQuery() == null) {
            command.setQuery("");
        }
        // 0. 提示词注入护栏：命中则拒绝，不进入检索与 LLM
        if (promptInjectionGuard != null) {
            PromptInjectionGuard.Result guardResult = promptInjectionGuard.check(command.getQuery());
            if (guardResult.rejected()) {
                sendSseError(emitter, promptInjectionGuard.rejectionMessage(guardResult));
                return;
            }
        }
        try {
            // 1-4. 检索链路（与 ask() 一致）
            SearchRequest searchRequest = new SearchRequest();
            searchRequest.setQuery(command.getQuery());
            searchRequest.setKnowledgeBaseIds(command.getKbIds());
            int topK = command.getTopK() != null ? command.getTopK() : 8;
            searchRequest.setLimit(Math.min(topK, 20));
            applySearchOverrides(searchRequest, command.getSearchOverrides());
            applyDefaultContextWindow(searchRequest, command);
            applyAuthorizationFilter(searchRequest);

            // §12 意图路由（与 ask() 同口径）
            IntentRoutingService.Decision intentDecision = intentRoutingService != null
                ? intentRoutingService.resolve(searchRequest) : null;
            boolean intentApplied = intentDecision != null && intentDecision.isApplied();
            boolean chatMode = intentApplied
                && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.CHAT;
            // image_only：只看图不查库，强制跳过检索（OCR 文字仍留在 query 作为 LLM 上下文）
            if (imageOnlyMode) {
                chatMode = true;
            }
            boolean webMode = !imageOnlyMode && intentApplied
                && intentDecision.getIntent() == com.airag.domain.search.vo.SearchIntent.WEB;

            List<SearchHitVO> hits;
            if (chatMode) {
                hits = Collections.emptyList();
            } else if (webMode) {
                java.util.List<SearchHitVO> webHits = intentRoutingService.searchWeb(command.getQuery());
                if (webHits.isEmpty()) {
                    searchRequest.setIntent(com.airag.domain.search.vo.SearchIntent.KB.value());
                    hits = searchDomainService.search(searchRequest).getHits();
                    webMode = false;
                } else {
                    hits = webHits;
                }
            } else {
                hits = searchDomainService.search(searchRequest).getHits();
            }
            imageUrlBackfillService.backfill(hits);
            if (hits == null) {
                hits = Collections.emptyList();
            }
            // 4.3 资源级 ACL：与 ask() 同口径，显式 deny 的文档不进上下文/引用
            hits = applyItemAcl(hits);
            // 4.4 FAQ 直接回答：达 KB 阈值时直接推标准答案，跳过 LLM（与 ask() 一致）
            com.airag.application.faq.FaqMatchService.FaqMatch faqDirect = resolveFaqDirectMatch(command);
            if (faqDirect != null) {
                sendFaqDirectStream(command, emitter, faqDirect, startMs);
                return;
            }

            // 4.41 确定性拒答：与 ask() 同口径，top-1 分数低于阈值时流式拒答，不调 LLM
            if (refusalPolicy != null) {
                AnswerRefusalPolicy.Decision decision = refusalPolicy.decide(hits);
                if (decision.refuse()) {
                    // 与正常流一致：text 事件携带 delta，前端直接追加显示
                    sendSseEvent(emitter, "text", java.util.Map.of("delta", decision.message()));
                    sendSseEvent(emitter, "done", java.util.Map.of("answerSource", "refused"));
                    emitter.complete();
                    return;
                }
            }

            // 4.4.1 上下文装配（与 ask() 同口径）
            contextHits = buildContextHits(hits, command);

            // 5. 解析模型并构建 prompt（与 ask() 一致）
            ResolvedChatModel resolved = resolveChatModel(command.getKbIds());
            if (resolved == null || resolved.chatModel() == null) {
                sendSseError(emitter, "LLM 模型未配置，请联系管理员在模型管理页配置 LLM 模型");
                return;
            }
            resolvedModelCode = resolved.modelCode();
            // 关系增强：KB 页面开关打开即生效，配置文件 enable-graph-context 仅作全局兜底。
            SearchDomainService.GraphContext graphContext = isGraphContextEnabled(command.getKbIds())
                ? searchDomainService.buildGraphContext(command.getQuery(), searchRequest.getKnowledgeBaseIds())
                : SearchDomainService.GraphContext.empty();
            String graphText = graphContext.text();
            String historyText = resolveHistory(command);
            if (historyText == null) {
                historyText = "";
            }
            String prompt = buildAskPrompt(command.getQuery(), contextHits, graphText, historyText, chatMode);
            if (promptLifecycleEnabled && command.getKbIds() != null && !command.getKbIds().isEmpty()) {
                java.util.Map<String, String> variables = new java.util.LinkedHashMap<>();
                variables.put("query", command.getQuery() == null ? "" : command.getQuery());
                variables.put("contexts", buildContextText(contextHits));
                variables.put("graph_context", graphText);
                variables.put("conversation_history", historyText);
                variables.put("citation_instructions", answerCitationsEnabled ? "Use only supplied [S#] markers." : "");
                variables.put("locale", "zh-CN");
                prompt = promptLifecycleService.resolve(command.getKbIds().get(0), variables, prompt);
            }

            // 6. 流式生成
            GenAiSpan llmSpan = observability.start("gen_ai.chat", "CLIENT", null)
                .attr("gen_ai.system", "openai")
                .attr("gen_ai.operation.name", "chat")
                .attr("gen_ai.request.model", resolvedModelCode == null ? "unknown" : resolvedModelCode)
                .attr("rag.span.type", "ask_stream");
            if (observability.captureContent() && command.getQuery() != null) {
                llmSpan.attr("gen_ai.prompt", truncate(command.getQuery(), 2000));
            }
            final GenAiSpan streamSpan = llmSpan;
            // 主备切换（流式）：建流前若主模型熔断已打开且有可用备用，直接用备用建流，
            // 避免向已故障的主供应商发流。中途错误维持 doOnError 原语义（不重复推送已输出的 delta）。
            ResilienceCircuitBreaker streamBreaker = resilienceRegistry != null
                    ? resilienceRegistry.get(ResilienceRegistry.LLM) : null;
            boolean useFallbackForStream = resolved.fallbackChatModel() != null
                    && streamBreaker != null
                    && resilienceRegistry.isEnabled()
                    && streamBreaker.state() == ResilienceCircuitBreaker.State.OPEN;
            ChatClient chatClient = ChatClient.builder(
                    useFallbackForStream ? resolved.fallbackChatModel() : resolved.chatModel()).build();
            if (useFallbackForStream) {
                resolvedModelCode = resolved.fallbackModelCode();
                llmSpan.attr("rag.llm.failover", "primary_to_fallback")
                       .attr("rag.llm.fallback_model", resolved.fallbackModelCode());
                LOGGER.warn("【主备切换·流式】主模型熔断打开，改用备用建流 | fallback={}", resolved.fallbackModelCode());
            }
            StringBuilder fullAnswer = new StringBuilder();
            final String modelCodeRef = resolvedModelCode;
            final List<SearchHitVO> refs = contextHits;
            final Usage[] lastUsage = new Usage[1];
            // 输出脱敏：流式尾缓冲，保证跨 chunk 的 PII 不被拆断后漏脱；缺失时原样透传
            final com.airag.domain.search.service.OutputDesensitizer.StreamMasker streamMasker =
                outputDesensitizer == null ? null : outputDesensitizer.newStreamMasker();

            // P2-15: 图片提问（流式，支持多图）——非法输入抛 IllegalArgumentException，由外层 catch 明确提示
            final List<Media> streamImageMedias = resolveImageMedias(command);
            final Media[] streamImageMediaArray = streamImageMedias.toArray(new Media[0]);
            final String finalStreamPrompt = prompt;
            var streamPromptSpec = streamImageMediaArray.length == 0
                ? chatClient.prompt().user(finalStreamPrompt)
                : chatClient.prompt().user(u -> u.text(finalStreamPrompt).media(streamImageMediaArray));

            streamPromptSpec
                .stream()
                .chatResponse()
                .doOnNext(chunk -> {
                    // 捕获聚合 usage（通常随最后一个 chunk 返回）
                    try {
                        if (chunk.getMetadata() != null && chunk.getMetadata().getUsage() != null
                            && chunk.getMetadata().getUsage().getTotalTokens() != null
                            && chunk.getMetadata().getUsage().getTotalTokens() > 0) {
                            lastUsage[0] = chunk.getMetadata().getUsage();
                        }
                    } catch (Exception ignore) {
                        // usage 缺失不影响流式输出
                    }
                    List<Generation> generations = chunk.getResults();
                    if (generations == null) {
                        return;
                    }
                    for (Generation generation : generations) {
                        if (generation.getOutput() == null) {
                            continue;
                        }
                        String delta = generation.getOutput() instanceof AssistantMessage am
                            ? am.getText() : generation.getOutput().getText();
                        if (delta != null && !delta.isEmpty()) {
                            fullAnswer.append(delta);
                            // 输出脱敏：仅改写推送给用户的增量，fullAnswer 保留原文用于落库/评分
                            String outDelta = streamMasker == null ? delta : streamMasker.push(delta);
                            if (outDelta != null && !outDelta.isEmpty()) {
                                sendSseEvent(emitter, "text", java.util.Map.of("delta", outDelta));
                            }
                        }
                    }
                })
                .doOnComplete(() -> {
                    try {
                        // 输出脱敏：冲刷尾部缓冲，推送最后一段增量
                        if (streamMasker != null) {
                            String tail = streamMasker.finish();
                            if (tail != null && !tail.isEmpty()) {
                                sendSseEvent(emitter, "text", java.util.Map.of("delta", tail));
                            }
                        }
                        // 引用推送
                        if (!refs.isEmpty()) {
                            List<java.util.Map<String, Object>> refList = new ArrayList<>();
                            for (SearchHitVO hit : refs) {
                                java.util.Map<String, Object> ref = new java.util.LinkedHashMap<>();
                                ref.put("title", hit.getTitle());
                                ref.put("itemTitle", hit.getItemTitle());
                                ref.put("snippet", hit.getSnippet());
                                ref.put("sourceUrl", hit.getSourceUrl());
                                ref.put("score", hit.getScore());
                                ref.put("chunkType", hit.getChunkType());
                                ref.put("sourcePage", hit.getSourcePage());
                                // 命中图片（整图文件或文档内嵌图）时前端展示缩略图
                                if (hit.getImageUrl() != null && !hit.getImageUrl().isBlank()) {
                                    ref.put("imageUrl", hit.getImageUrl());
                                }
                                refList.add(ref);
                            }
                            sendSseEvent(emitter, "references", java.util.Map.of("hits", refList));
                        }
                        // 关系增强依据（只增不改）：关系三元组 + 可回链原文的分块，
                        // 供前端展示「关系依据」标签，让用户看见图谱为何影响答案。
                        if (!graphContext.relations().isEmpty()) {
                            java.util.Map<String, Object> evidence = new java.util.LinkedHashMap<>();
                            evidence.put("relations", graphContext.relations().stream().limit(8).toList());
                            List<java.util.Map<String, Object>> evidenceHits = new java.util.ArrayList<>();
                            for (SearchHitVO hit : graphContext.chunks().stream().limit(5).toList()) {
                                java.util.Map<String, Object> ev = new java.util.LinkedHashMap<>();
                                ev.put("title", hit.getTitle());
                                ev.put("itemTitle", hit.getItemTitle());
                                ev.put("itemId", hit.getItemId());
                                ev.put("chunkId", hit.getChunkId());
                                ev.put("sourceUrl", hit.getSourceUrl());
                                ev.put("snippet", hit.getSnippet());
                                evidenceHits.add(ev);
                            }
                            evidence.put("hits", evidenceHits);
                            sendSseEvent(emitter, "graph_evidence", evidence);
                        }
                        // 落库（含 usage）
                        Usage usage = lastUsage[0];
                        if (usage != null && usage.getTotalTokens() != null) {
                            streamSpan.attr("gen_ai.usage.input_tokens", usage.getPromptTokens())
                                .attr("gen_ai.usage.output_tokens", usage.getCompletionTokens())
                                .attr("gen_ai.response.model", modelCodeRef == null ? "unknown" : modelCodeRef);
                        }
                        if (observability.captureContent()) {
                            streamSpan.attr("gen_ai.completion", truncate(fullAnswer.toString(), 2000));
                        }
                        streamSpan.attr("gen_ai.response.length", fullAnswer.length());
                        observability.finish(streamSpan);
                        Long queryLogId = saveAskLog(command, refs, fullAnswer.toString(), usage, modelCodeRef, startMs);
                        appendHistory(command, command.getQuery(), fullAnswer.toString());
                        java.util.Map<String, Object> done = new java.util.LinkedHashMap<>();
                        done.put("queryLogId", queryLogId);
                        // §12 意图回显
                        if (intentApplied && intentDecision != null) {
                            done.put("intent", intentDecision.getIntent().value());
                        }
                        // v2.3: 模型名与 usage 解耦，无 usage 时也要告知前端实际使用的模型
                        if (modelCodeRef != null) {
                            done.put("llmModel", modelCodeRef);
                        }
                        // P0-2: 答案级可信度（证据支撑度估计，非事实验证）
                        if (confidenceScorer != null && confidenceScorer.isEnabled()) {
                            try {
                                AnswerConfidenceScorer.Confidence confidence =
                                    confidenceScorer.score(fullAnswer.toString(), refs);
                                if (confidence != null) {
                                    done.put("answerConfidence", confidence.score());
                                    done.put("answerConfidenceLevel", confidence.level());
                                }
                            } catch (RuntimeException ignore) {
                                // 评分失败不影响 done 事件
                            }
                        }
                        // 开放式证据冲突标注：内置 Prompt 约束已生效，此处回传答案显式声明的冲突提示
                        if (evidenceConflictDetector != null && evidenceConflictDetector.isActive()) {
                            try {
                                List<EvidenceConflictVO> conflicts =
                                        evidenceConflictDetector.annotate(fullAnswer.toString(), java.util.List.of());
                                if (!conflicts.isEmpty()) {
                                    done.put("evidenceConflicts", conflicts);
                                    done.put("conflictWarning", true);
                                }
                            } catch (RuntimeException ignore) {
                                // 冲突标注失败不影响 done 事件
                            }
                        }
                        if (usage != null && usage.getTotalTokens() != null) {
                            java.util.Map<String, Object> usageMap = new java.util.LinkedHashMap<>();
                            usageMap.put("llmModel", modelCodeRef);
                            usageMap.put("promptTokens", usage.getPromptTokens());
                            usageMap.put("completionTokens", usage.getCompletionTokens());
                            usageMap.put("totalTokens", usage.getTotalTokens());
                            try {
                                usageMap.put("costEstimate", llmCostProperties.estimateCost(modelCodeRef,
                                    usage.getPromptTokens() != null ? usage.getPromptTokens() : 0,
                                    usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0));
                            } catch (Exception ignore) {
                                // 单价未配置时省略
                            }
                            done.put("usage", usageMap);
                        }
                        sendSseEvent(emitter, "done", done);
                        emitter.complete();
                    } catch (Exception e) {
                        LOGGER.warn("ask_stream complete failed", e);
                        sendSseError(emitter, "收尾处理失败: " + e.getMessage());
                    }
                })
                .doOnError(error -> {
                    LOGGER.warn("ask_stream llm error", error);
                    observability.fail(streamSpan, "LLM_STREAM_ERROR");
                    sendSseError(emitter, "LLM 流式生成失败: " + error.getMessage());
                })
                .subscribe();
        } catch (Exception e) {
            LOGGER.warn("ask_stream failed", e);
            String errorMsg = (e instanceof IllegalArgumentException)
                ? "图片输入无效：" + e.getMessage()
                : "流式问答失败: " + e.getMessage();
            sendSseError(emitter, errorMsg);
        }
    }

    /** FAQ 直接回答的流式版本：推送完整答案 + 引用 + done，不调用 LLM、无 usage。 */
    private void sendFaqDirectStream(AskCommand command, SseEmitter emitter,
                                     com.airag.application.faq.FaqMatchService.FaqMatch faqMatch,
                                     long startMs) {
        SearchHitVO faqHit = faqMatchService.toHit(faqMatch);
        String answer = faqMatch.faq().getAnswer() == null ? "" : faqMatch.faq().getAnswer();
        // 输出脱敏：仅改写推送给用户的正文，落库 answer 保留原文用于审计溯源
        String outAnswer = outputDesensitizer == null ? answer : outputDesensitizer.apply(answer);
        // 一次性推送答案（作为单个 text 增量，前端 SSE 累积逻辑无需改动）
        if (!outAnswer.isEmpty()) {
            sendSseEvent(emitter, "text", java.util.Map.of("delta", outAnswer));
        }
        // 引用
        List<java.util.Map<String, Object>> refList = new ArrayList<>();
        java.util.Map<String, Object> ref = new java.util.LinkedHashMap<>();
        ref.put("title", faqHit.getTitle());
        ref.put("itemTitle", faqHit.getItemTitle());
        ref.put("snippet", faqHit.getSnippet());
        ref.put("sourceUrl", faqHit.getSourceUrl());
        ref.put("score", faqHit.getScore());
        ref.put("chunkType", faqHit.getChunkType());
        ref.put("sourcePage", faqHit.getSourcePage());
        refList.add(ref);
        sendSseEvent(emitter, "references", java.util.Map.of("hits", refList));
        // 落库 + done
        Long queryLogId = saveAskLog(command, List.of(faqHit), answer, null, "faq_direct", startMs);
        appendHistory(command, command.getQuery(), answer);
        java.util.Map<String, Object> done = new java.util.LinkedHashMap<>();
        done.put("queryLogId", queryLogId);
        done.put("llmModel", "faq_direct");
        done.put("answerSource", "faq_direct");
        if (confidenceScorer != null && confidenceScorer.isEnabled()) {
            AnswerConfidenceScorer.Confidence confidence = confidenceScorer.score(answer, List.of(faqHit));
            if (confidence != null) {
                done.put("answerConfidence", confidence.score());
                done.put("answerConfidenceLevel", confidence.level());
            }
        }
        sendSseEvent(emitter, "done", done);
        emitter.complete();
        LOGGER.info("【FAQ直接回答·流式】命中标准口径 | query={} | score={}",
            command.getQuery() == null ? "" : command.getQuery().substring(0, Math.min(command.getQuery().length(), 40)),
            faqMatch.score());
    }

    /**
     * 关系增强是否生效：KB 设置页开关（ext_attrs.enableGraph）打开即生效，
     * 配置文件 {@code rag.search.enable-graph-context} 作为全局兜底（默认关）。
     */
    private boolean isGraphContextEnabled(List<Long> kbIds) {
        return enableGraphContext || searchDomainService.isGraphEnabled(kbIds);
    }

    private void sendSseEvent(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(cn.hutool.json.JSONUtil.toJsonStr(data)));
        } catch (Exception e) {
            LOGGER.debug("SSE send failed, client may have disconnected", e);
            throw new RuntimeException("SSE send failed", e);
        }
    }

    private void sendSseError(SseEmitter emitter, String message) {
        try {
            emitter.send(SseEmitter.event().name("error")
                .data(cn.hutool.json.JSONUtil.toJsonStr(java.util.Map.of("message", message == null ? "unknown" : message))));
            emitter.complete();
        } catch (Exception e) {
            LOGGER.debug("SSE error send failed", e);
        }
    }

    /**
     * 解析结果：聊天模型 + 模型编码（编码用于 usage 落库与成本估算）+ 可选备用模型。
     *
     * <p>备用模型来自主模型的 {@code ext_config.fallbackModelCode}，未配置时为 null。
     * 主模型熔断/异常时可切到备用重试；切换后 usage 落库用备用模型编码。</p>
     */
    private record ResolvedChatModel(OpenAiChatModel chatModel, String modelCode, ModelVO model,
                                     OpenAiChatModel fallbackChatModel, String fallbackModelCode) {}

    /**
     * 解析 LLM 模型，构建 Spring AI {@link OpenAiChatModel}。
     *
     * <p>优先级：KB ext_attrs.llmModel → kb_model.isDefault=1 的 LLM 模型 → null</p>
     *
     * <p>模型构建逻辑与 {@code ChatbotAgent#buildChatModel} 保持一致。</p>
     */
    private ResolvedChatModel resolveChatModel(List<Long> kbIds) {
        String modelCode = null;
        // think 模式（问答场景）：页面开关 llmThinkingQa，默认 true（深度推理）；
        // 通过 Spring AI extraBody 透传 enable_thinking，无需改 LLM 协议。
        boolean thinkingQa = true;
        // 1. 从 KB 的 ext_attrs 读取 llmModel 与 think 开关
        if (kbIds != null && !kbIds.isEmpty()) {
            try {
                KbConfigVO kbConfig = knowledgeBaseDomainService.getConfig(kbIds.get(0));
                if (kbConfig != null) {
                    if (kbConfig.getLlmModel() != null && !kbConfig.getLlmModel().isBlank()) {
                        modelCode = kbConfig.getLlmModel();
                    }
                    if (kbConfig.getLlmThinkingQa() != null) {
                        thinkingQa = kbConfig.getLlmThinkingQa();
                    }
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to read llmModel/llmThinkingQa from KB config", e);
            }
        }

        // 2. 查找匹配的模型
        final String resolvedCode = modelCode;
        ModelVO model = null;
        List<ModelVO> llmModels = null;
        try {
            llmModels = modelDomainService.listByType("llm");
            // 2a. 按 modelCode 精确匹配
            if (resolvedCode != null && !resolvedCode.isBlank()) {
                model = llmModels.stream()
                    .filter(m -> resolvedCode.equals(m.getModelCode()))
                    .findFirst().orElse(null);
                if (model == null) {
                    LOGGER.warn("LLM model not found by code={}, falling back to isDefault=1", resolvedCode);
                }
            }
            // 2b. 回退：isDefault=1 的 LLM 模型
            if (model == null) {
                model = modelDomainService.getDefaultByType("llm");
                if (model != null) {
                    LOGGER.info("Using default LLM model: code={}", model.getModelCode());
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve LLM model", e);
            return null;
        }

        if (model == null) {
            LOGGER.warn("No LLM model configured in KB ext_attrs or kb_model isDefault=1");
            return null;
        }

        // 2c. 平台试用额度校验：trial 模型按团队额度判断，ENFORCE 超限直接拒绝
        if (trialQuotaUseCase != null && "trial".equals(model.getSource())) {
            Long teamId = PermissionHelper.getCurrentUserTeamId();
            java.util.Map<String, Object> check = trialQuotaUseCase.checkQuota(teamId, "llm");
            if (Boolean.FALSE.equals(check.get("allowed"))) {
                throw new com.airag.common.exception.BizException(
                        com.airag.common.constant.ErrorCodes.FORBIDDEN,
                        String.valueOf(check.get("reason")));
            }
        }

        // 3. 构建 OpenAiChatModel（与 ChatbotAgent.buildChatModel 一致），注入问答 think 开关
        OpenAiChatModel primary = buildChatModel(model, thinkingQa);

        // 4. 主备切换（可选）：从 ext_config.fallbackModelCode 解析备用模型。
        //    未配置 / 备用码无效 / 构建失败一律返回 null，主链路行为不变（fail-open）。
        OpenAiChatModel fallbackChatModel = null;
        String fallbackModelCode = null;
        String fallbackCode = com.airag.domain.model.service.ModelFailoverConfig
                .fallbackModelCode(model.getExtConfig());
        if (fallbackCode != null && !fallbackCode.equals(model.getModelCode())) {
            try {
                ModelVO fallbackModel = llmModels == null ? null : llmModels.stream()
                    .filter(m -> fallbackCode.equals(m.getModelCode()))
                    .findFirst().orElse(null);
                if (fallbackModel != null && allowTrialOrNot(fallbackModel)) {
                    fallbackChatModel = buildChatModel(fallbackModel, thinkingQa);
                    fallbackModelCode = fallbackModel.getModelCode();
                    LOGGER.info("LLM 备用模型已就绪 | primary={} | fallback={}",
                            model.getModelCode(), fallbackModelCode);
                } else if (fallbackModel == null) {
                    LOGGER.warn("备用模型编码在 kb_model 中不存在，主备切换不可用 | fallbackCode={}", fallbackCode);
                }
            } catch (Exception e) {
                LOGGER.warn("构建备用模型失败，本次不启用主备切换 | fallbackCode={}", fallbackCode, e);
            }
        }
        return new ResolvedChatModel(primary, model.getModelCode(), model,
                fallbackChatModel, fallbackModelCode);
    }

    /** 主备调用结果：LLM 响应 + 实际使用的模型编码（切换后为备用编码）。 */
    private record FailoverResult(ChatResponse response, String modelCode) {}

    /**
     * 带主备切换的同步 LLM 调用。
     *
     * <p>主模型走熔断器；主调用抛异常（含熔断打开）且配置了可用备用时，用备用模型重试一次。
     * 备用调用<b>绕过</b>同一熔断器——熔断保护的是主供应商链路，备用是逃生通道，若也被同一
     * 熔断器挡住则切换失去意义。重试仍失败则异常上抛，由调用方 catch 统一降级。</p>
     *
     * <p>fail-open：备用未配置时行为与原来完全一致（一次主调用）。</p>
     */
    private FailoverResult invokeChatWithFailover(ChatClient primaryClient,
                                                  ResilienceCircuitBreaker breaker,
                                                  ResolvedChatModel resolved, Media[] imageMedias,
                                                  String prompt, GenAiSpan span) throws Exception {
        String primaryCode = resolved.modelCode();
        boolean hasImages = imageMedias != null && imageMedias.length > 0;
        var primarySpec = !hasImages
                ? primaryClient.prompt().user(prompt).call()
                : primaryClient.prompt().user(u -> u.text(prompt).media(imageMedias)).call();
        try {
            ChatResponse resp = breaker != null && resilienceRegistry != null && resilienceRegistry.isEnabled()
                    ? breaker.call(primarySpec::chatResponse)
                    : primarySpec.chatResponse();
            return new FailoverResult(resp, primaryCode);
        } catch (Exception primaryError) {
            if (resolved.fallbackChatModel() == null) {
                throw primaryError; // 无备用：保持原行为，异常上抛
            }
            LOGGER.warn("【主备切换】主模型调用失败，改用备用 | primary={} | fallback={} | reason={}",
                    primaryCode, resolved.fallbackModelCode(), primaryError.getMessage());
            try {
                ChatClient fallbackClient = ChatClient.builder(resolved.fallbackChatModel()).build();
                var fallbackSpec = !hasImages
                        ? fallbackClient.prompt().user(prompt).call()
                        : fallbackClient.prompt().user(u -> u.text(prompt).media(imageMedias)).call();
                // 备用绕过熔断器，直接调用
                ChatResponse resp = fallbackSpec.chatResponse();
                if (span != null) {
                    span.attr("rag.llm.failover", "primary_to_fallback")
                        .attr("rag.llm.fallback_model", resolved.fallbackModelCode());
                }
                LOGGER.info("【主备切换】备用模型调用成功 | model={}", resolved.fallbackModelCode());
                return new FailoverResult(resp, resolved.fallbackModelCode());
            } catch (Exception fallbackError) {
                LOGGER.warn("【主备切换】备用模型也失败，本次问答降级 | fallback={} | reason={}",
                        resolved.fallbackModelCode(), fallbackError.getMessage());
                // 备用也失败：抛主异常（保留主链路的错误语义，避免暴露备用细节）
                throw primaryError;
            }
        }
    }

    /**
     * 备用模型的试用额度校验，与主模型口径一致：trial 模型超限则不允许作为备用。
     * 备用不合规时静默禁用主备，不能因为备用模型绕过额度策略。
     */
    private boolean allowTrialOrNot(ModelVO model) {
        if (trialQuotaUseCase != null && "trial".equals(model.getSource())) {
            Long teamId = PermissionHelper.getCurrentUserTeamId();
            java.util.Map<String, Object> check = trialQuotaUseCase.checkQuota(teamId, "llm");
            return !Boolean.FALSE.equals(check.get("allowed"));
        }
        return true;
    }

    /**
     * 构建 Spring AI {@link OpenAiChatModel}。
     *
     * <p>与 {@code ChatbotAgent#buildChatModel} 模式完全一致：temperature=0.7，
     * maxTokens 取自 kb_model 表配置。</p>
     */
    private OpenAiChatModel buildChatModel(ModelVO model) {
        return buildChatModel(model, true);
    }

    /** 构建 OpenAiChatModel；thinkingQa=false 时通过 extraBody 下发 enable_thinking=false 关闭深度思考。 */
    private OpenAiChatModel buildChatModel(ModelVO model, boolean thinkingQa) {
        String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());

        // v2.2: 规范化 baseUrl，剥离用户多填的 /v1 或 completions 后缀，
        // 避免底层客户端再拼 /v1/chat/completions 造成 /v1/v1 → 404。
        String baseUrl = OpenAiBaseUrlNormalizer.normalize(model.getApiUrl());
        OpenAIClient openAIClient = OpenAIOkHttpClient.builder()
            .baseUrl(baseUrl)
            .apiKey(apiKey)
            .build();

        // Spring AI 2.1.0：流式实际走 options 的 baseUrl + apiKey，需配全
        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
            .baseUrl(baseUrl)
            .apiKey(apiKey)
            .model(model.getModelCode())
            .temperature(0.7);
        if (model.getMaxTokens() != null) {
            optionsBuilder.maxTokens(model.getMaxTokens());
        }
        // think 模式关闭时透传 enable_thinking=false（OpenAI 兼容推理模型通用参数）。
        // 默认 true 时不注入，让模型走其自身默认（避免强制开启不支持的模型报错）。
        if (!thinkingQa) {
            optionsBuilder.extraBody(java.util.Map.of("enable_thinking", false));
        }

        LOGGER.info("Resolved LLM model: code={} apiUrl={}", model.getModelCode(), model.getApiUrl());
        return OpenAiChatModel.builder()
            .openAiClient(openAIClient)
            .options(optionsBuilder.build())
            .build();
    }

    /** 把中文错误提示归类为短错误码，供可观测属性使用（不含正文/堆栈）。 */
    private static String classifyLlmError(String message) {
        if (message == null || message.isEmpty()) return "LLM_UNKNOWN";
        if (message.contains("403")) return "LLM_QUOTA_403";
        if (message.contains("404")) return "LLM_BAD_URL_404";
        if (message.contains("401")) return "LLM_UNAUTHORIZED_401";
        if (message.contains("超时") || message.contains("连接")) return "LLM_TIMEOUT";
        if (message.contains("未配置")) return "LLM_NOT_CONFIGURED";
        return "LLM_ERROR";
    }

    /**
     * 把 LLM 调用异常翻译成可操作的中文提示，避免把 404/403 原始报文直接抛给终端用户。
     */
    private static String friendlyLlmError(Throwable e) {
        String raw = e == null ? "" : String.valueOf(e.getMessage());
        String lower = raw.toLowerCase();
        if (lower.contains("403") || lower.contains("quota") || lower.contains("insufficient")) {
            return "LLM 服务额度不足或无权访问（403）。请检查模型密钥余额，或在模型管理页切换为可用模型后重试。";
        }
        if (lower.contains("404")) {
            return "LLM 接口地址配置有误（404）。请在模型管理页核对 api_url（通常填到 /v1 即可，系统会自动补 /chat/completions）。";
        }
        if (lower.contains("401") || lower.contains("unauthorized") || lower.contains("invalid api key")) {
            return "LLM 密钥无效（401）。请在模型管理页更新 API Key。";
        }
        if (lower.contains("timeout") || lower.contains("timed out") || lower.contains("connect")) {
            return "连接 LLM 服务失败或超时，请稍后重试或检查 api_url 可达性。";
        }
        String detail = raw.length() > 200 ? raw.substring(0, 200) : raw;
        return "LLM 生成答案失败：" + (detail.isEmpty() ? e.getClass().getSimpleName() : detail);
    }

    /**
     * 构建 RAG 问答提示词。
     *
     * <p>格式与原 Python {@code LlmWorker._build_prompt} 完全一致：
     * "Based on the following context..." 前缀 + 编号上下文片段。</p>
     */
    private String buildAskPrompt(String query, List<SearchHitVO> contextHits, String graphText) {
        return buildAskPrompt(query, contextHits, graphText, null);
    }

    /** 带多轮历史的 prompt 构建；chatMode=true 时使用通用聊天提示，不注入「证据不足」约束。 */
    private String buildAskPrompt(String query, List<SearchHitVO> contextHits, String graphText,
                                  String historyText, boolean chatMode) {
        if (chatMode) {
            StringBuilder sb = new StringBuilder();
            sb.append("You are a helpful conversational assistant. Answer the user's message naturally.\n");
            if (historyText != null && !historyText.isBlank()) {
                sb.append("Conversation history (most recent last):\n").append(historyText).append("\n\n");
            }
            sb.append("User: ").append(query).append("\nAssistant:");
            return sb.toString();
        }
        return buildAskPrompt(query, contextHits, graphText, historyText);
    }

    /** 带多轮历史的 prompt 构建：历史置于证据之后、问题之前，明确标注为历史对话。 */
    private String buildAskPrompt(String query, List<SearchHitVO> contextHits, String graphText, String historyText) {
        StringBuilder sb = new StringBuilder();
        if (graphText != null && !graphText.isBlank()) {
            sb.append("Based on the following knowledge graph structure, use it to answer relational questions.\n")
                .append(graphText).append("\n\n");
        }
        if (contextHits == null || contextHits.isEmpty()) {
            sb.append("No authorized knowledge-base evidence was retrieved. State that evidence is insufficient when needed.\n")
                .append("Question: ").append(query).append("\nAnswer:");
            return sb.toString();
        }
        sb.append("Based only on the following authorized context, answer the question.");
        if (answerCitationsEnabled) {
            sb.append(" Cite every factual claim with one or more supplied markers such as [S1]. ")
                .append("Never invent a marker; if the context is insufficient, say so clearly.");
        }
        if (evidenceConflictDetector != null) {
            sb.append(evidenceConflictDetector.promptInstruction(answerCitationsEnabled));
        }
        sb.append("\n\n");
        for (int i = 0; i < contextHits.size(); i++) {
            SearchHitVO hit = contextHits.get(i);
            String title = hit.getTitle() != null ? hit.getTitle() : "";
            String snippet = hit.getSnippet() != null ? hit.getSnippet() : "";
            if (answerCitationsEnabled) {
                sb.append("[S").append(i + 1).append("] ");
            } else {
                sb.append("[").append(i + 1).append("] ");
            }
            // 阶段 1 Level 0：元数据前缀（文件名/标题路径/页码）先于正文进入 LLM 上下文。
            String label = hit.getContextLabel();
            if (label != null && !label.isBlank() && !label.equals(title)) {
                sb.append(label).append("\n");
            }
            sb.append(title).append("\n").append(snippet).append("\n\n");
        }
        if (historyText != null && !historyText.isBlank()) {
            sb.append("Conversation history (most recent last; use only for context resolution):\n")
                .append(historyText).append("\n\n");
        }
        sb.append("Question: ").append(query).append("\nAnswer:");
        return sb.toString();
    }

    private String buildContextText(List<SearchHitVO> contextHits) {
        StringBuilder value = new StringBuilder();
        if (contextHits == null) return "";
        for (int i = 0; i < contextHits.size(); i++) {
            SearchHitVO hit = contextHits.get(i);
            value.append(answerCitationsEnabled ? "[S" + (i + 1) + "] " : "[" + (i + 1) + "] ");
            String label = hit.getContextLabel();
            if (label != null && !label.isBlank()) {
                value.append(label).append("\n");
            }
            value.append(hit.getTitle() == null ? "" : hit.getTitle()).append("\n")
                .append(hit.getSnippet() == null ? "" : hit.getSnippet()).append("\n\n");
        }
        return value.toString();
    }

    /**
     * 从模型答案中解析 [S1] 形式的引用，并只返回本次授权上下文内的有效引用。
     * 引用有效仅表示可追溯到选中证据，不等价于事实真伪已经过语义验证。
     */
    private void populateGrounding(AskResponse response, String answer, List<SearchHitVO> contextHits) {
        if (contextHits == null || contextHits.isEmpty()) {
            response.setCitations(Collections.emptyList());
            response.setCitationCoverage(0d);
            response.setGroundingStatus(answer == null || answer.isBlank() ? "ungrounded" : "ungrounded");
            response.setProvenanceAvailable(false);
            return;
        }
        Set<Integer> citedIndexes = new LinkedHashSet<>();
        if (answer != null && !answer.isBlank()) {
            Matcher matcher = Pattern.compile("\\[S(\\d+)]", Pattern.CASE_INSENSITIVE).matcher(answer);
            while (matcher.find()) {
                try {
                    int index = Integer.parseInt(matcher.group(1));
                    if (index >= 1 && index <= contextHits.size()) {
                        citedIndexes.add(index);
                    }
                } catch (NumberFormatException ignored) {
                    // 正则已限制数字；防御性忽略溢出/异常值
                }
            }
        }
        List<AnswerCitationVO> citations = new ArrayList<>();
        for (Integer index : citedIndexes) {
            SearchHitVO hit = contextHits.get(index - 1);
            AnswerCitationVO citation = new AnswerCitationVO();
            citation.setCitationKey("S" + index);
            citation.setItemId(hit.getItemId());
            citation.setChunkId(hit.getChunkId());
            citation.setKbId(hit.getKbId());
            citation.setTitle(hit.getTitle());
            citation.setSnippet(hit.getSnippet());
            citation.setSourceType(hit.getSourceType());
            citation.setSourceRef(hit.getSourceRef());
            citation.setSourceUrl(hit.getSourceUrl());
            citation.setSourcePage(hit.getSourcePage());
            citation.setCellRef(extractCellRef(hit.getSnippet()));
            citation.setRank(index);
            citation.setScore(hit.getScore());
            citation.setValid(true);
            citation.setAvailability("available");
            citations.add(citation);
        }
        response.setCitations(citations);
        double coverage = (double) citations.size() / contextHits.size();
        response.setCitationCoverage(Math.round(coverage * 10000d) / 10000d);
        response.setGroundingStatus(citations.isEmpty() ? "ungrounded"
            : (citations.size() == contextHits.size() ? "grounded" : "partially_grounded"));
        // 此阶段先输出可验证引用；持久 provenance 在后续迁移/旁路仓储可用时再置 true。
        response.setProvenanceAvailable(false);
    }

    /**
     * 内容去重：按 snippet 文本相似度去重后取前 N 条作为 LLM 上下文。
     *
     * <p>设计意图：长文档的不同 chunk 可能内容高度重复（如流程图分块），
     * 直接按 fusedScore 截断会浪费 LLM 上下文窗口。此方法先按内容去重，
     * 确保送入 LLM 的每条上下文都是内容不重复的。</p>
     *
     * <p>去重策略：按 content hash（snippet 前 200 字符的归一化摘要）去重，
     * 相同 hash 的命中只保留第一条（分数最高的）。</p>
     *
     * @param hits  按 fusedScore 降序排列的检索结果
     * @param limit 去重后最多保留条数
     * @return 去重后的上下文列表，最多 limit 条
     */
    /**
     * 解析 FAQ 直接回答：读取各 KB 配置的 faqPriorityThreshold，取最小值（多库取最宽松），
     * 命中达阈值则返回该 FAQ；FAQ 服务缺失/配置异常时返回 null，退回正常 LLM 链路。
     */
    private com.airag.application.faq.FaqMatchService.FaqMatch resolveFaqDirectMatch(AskCommand command) {
        if (faqMatchService == null || command.getQuery() == null || command.getQuery().isBlank()) {
            return null;
        }
        // needSearchOnly 语义是"只检索不生成"，不应走直接回答
        if (Boolean.TRUE.equals(command.getNeedSearchOnly())) {
            return null;
        }
        try {
            double threshold = resolveFaqThreshold(command.getKbIds());
            com.airag.application.faq.FaqMatchService.FaqMatch matched =
                    faqMatchService.directMatch(command.getQuery(), command.getKbIds(), threshold);
            if (matched == null || itemAclFilter == null) {
                return matched;
            }
            // FAQ 级 ACL：被显式 deny 的标准口径不得直接回答
            List<SearchHitVO> faqHit = itemAclFilter.filterFaqs(List.of(faqMatchService.toHit(matched)));
            return faqHit.isEmpty() ? null : matched;
        } catch (RuntimeException e) {
            LOGGER.warn("【FAQ直接回答】判定失败，退回LLM链路 | reason={}", e.getMessage());
            return null;
        }
    }

    /** 解析图片输入为 Media；未开启/无图片返回 null，非法输入抛 IllegalArgumentException。 */
    private Media resolveImageMedia(AskCommand command) {
        List<Media> medias = resolveImageMedias(command);
        return medias.isEmpty() ? null : medias.get(0);
    }

    /** 是否有图片输入（多图或单图）。 */
    private boolean hasImages(AskCommand command) {
        boolean multi = command.getImages() != null && !command.getImages().isEmpty();
        boolean single = command.getImageBase64() != null && !command.getImageBase64().isBlank();
        return multi || single;
    }

    /** image_only 模式：只看图不查库（显式 imageMode=image_only 才生效）。 */
    private boolean isImageOnlyMode(AskCommand command) {
        return "image_only".equalsIgnoreCase(command.getImageMode()) && hasImages(command);
    }

    /**
     * 解析所有图片为 Media 列表（支持多图）；未开启/无图片返回空列表。
     *
     * <p>多图优先：images 非空时走 resolveAll；否则兼容单图 imageBase64。</p>
     */
    private List<Media> resolveImageMedias(AskCommand command) {
        if (multimodalImageSupport == null || !multimodalImageSupport.isEnabled()) {
            return List.of();
        }
        if (command.getImages() != null && !command.getImages().isEmpty()) {
            return multimodalImageSupport.resolveAll(command.getImages());
        }
        Media single = multimodalImageSupport.resolve(command.getImageBase64(), command.getImageMime());
        return single == null ? List.of() : List.of(single);
    }

    /**
     * 查询侧 OCR 前置（图文问答模式2）：把图片文字并入 query，使其同时参与护栏/检索/生成。
     *
     * <p>仅在 ocr_rag 模式（默认）、有图片、ocrEnabled 未显式关闭时执行。
     * fail-soft：网关缺失/无视觉模型/OCR 失败都不影响问答，query 保持不变。</p>
     *
     * @return OCR 文字（便于日志/测试观测），无则空串
     */
    private String applyQueryOcr(AskCommand command) {
        if (isImageOnlyMode(command) || Boolean.FALSE.equals(command.getOcrEnabled())) {
            return "";
        }
        if (!hasImages(command) || pythonServiceGateway == null) {
            return "";
        }
        Map<String, Object> modelConfig = buildOcrModelConfig();
        if (modelConfig.isEmpty()) {
            LOGGER.debug("【查询侧OCR】未配置视觉模型，跳过 OCR 增强");
            return "";
        }
        List<ImageInput> images = command.getImages() != null && !command.getImages().isEmpty()
                ? command.getImages()
                : List.of(new ImageInput(command.getImageBase64(), command.getImageMime()));
        String ocrText = pythonServiceGateway.ocrImages(images, modelConfig);
        if (ocrText == null || ocrText.isBlank()) {
            return "";
        }
        String original = command.getQuery() == null ? "" : command.getQuery();
        String merged = original.isBlank() ? ocrText : original + "\n\n" + ocrText;
        command.setQuery(merged);
        LOGGER.info("【查询侧OCR】文字已并入 query | ocrLen={}", ocrText.length());
        return ocrText;
    }

    /** 构建视觉模型明文配置（供 Python OCR 复用）；无 multimodal 模型时返回空 map。 */
    private Map<String, Object> buildOcrModelConfig() {
        try {
            List<ModelVO> models = modelDomainService.listByType("multimodal");
            if (models == null || models.isEmpty()) {
                return Map.of();
            }
            ModelVO model = models.stream().filter(m -> Boolean.TRUE.equals(m.getIsDefault()))
                    .findFirst().orElse(models.get(0));
            Map<String, Object> config = new java.util.LinkedHashMap<>();
            config.put("model", model.getModelCode());
            config.put("api_url", model.getApiUrl());
            config.put("api_key", apiKeyResolver.resolve(model.getApiKeyRef()));
            if (model.getMaxTokens() != null) {
                config.put("max_tokens", model.getMaxTokens());
            }
            return config;
        } catch (Exception e) {
            LOGGER.warn("【查询侧OCR】解析视觉模型配置失败，跳过 OCR | reason={}", e.getMessage());
            return Map.of();
        }
    }

    /** 加载多轮历史文本；服务缺失/关闭/归属不符时返回 null（不注入），不影响主链路。 */
    private String resolveHistory(AskCommand command) {
        if (conversationService == null || !conversationService.isEnabled()
                || command.getConversationId() == null || command.getConversationId().isBlank()) {
            return null;
        }
        return conversationService.loadHistory(command.getConversationId(), PermissionHelper.getCurrentUserId());
    }

    /** 记录本轮问答到会话历史；失败已由服务内部降级，不影响响应。 */
    private void appendHistory(AskCommand command, String question, String answer) {
        if (conversationService == null || !conversationService.isEnabled()
                || command.getConversationId() == null || command.getConversationId().isBlank()) {
            return;
        }
        try {
            conversationService.append(command.getConversationId(), PermissionHelper.getCurrentUserId(), question, answer);
        } catch (RuntimeException e) {
            LOGGER.warn("【多轮问答】记录失败，不影响问答 | reason={}", e.getMessage());
        }
    }

    /** 答案级可信度评分；评分器缺失/关闭时跳过，不影响既有响应。 */
    private void applyConfidence(AskResponse response, String answer, List<SearchHitVO> contextHits) {
        if (confidenceScorer == null || !confidenceScorer.isEnabled()) {
            return;
        }
        try {
            AnswerConfidenceScorer.Confidence confidence = confidenceScorer.score(answer, contextHits);
            if (confidence != null) {
                response.setAnswerConfidence(confidence.score());
                response.setAnswerConfidenceLevel(confidence.level());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("【可信度评分】接入失败，跳过 | reason={}", e.getMessage());
        }
    }

    /** 证据冲突标注；组件缺失或全关时跳过，不改变既有响应。 */
    private void applyConflictAnnotations(AskResponse response, String answer,
                                          List<EvidenceConflictVO> detectedConflicts) {
        if (evidenceConflictDetector == null || !evidenceConflictDetector.isActive()) {
            return;
        }
        try {
            List<EvidenceConflictVO> conflicts =
                    evidenceConflictDetector.annotate(answer, detectedConflicts);
            response.setEvidenceConflicts(conflicts);
            response.setConflictWarning(!conflicts.isEmpty());
        } catch (RuntimeException e) {
            LOGGER.warn("【证据冲突标注】接入失败，跳过 | reason={}", e.getMessage());
        }
    }

    /** 资源级 ACL 过滤文档命中；随后叠加审批发布态（P1-7）与文档级密级（v2.2）过滤。过滤器缺失时原样返回。 */
    private List<SearchHitVO> applyItemAcl(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        if (itemAclFilter != null) {
            hits = itemAclFilter.filterItems(hits);
        }
        // 源端 ACL（P3）：平台规则之后叠加，fail-closed。
        if (sourceAclFilter != null) {
            hits = sourceAclFilter.filter(hits);
        }
        if (itemReviewFilter != null) {
            hits = itemReviewFilter.filter(hits);
        }
        if (classificationFilter != null) {
            hits = classificationFilter.filter(hits);
        }
        return hits;
    }

    /** 读取 KB 的 faqPriorityThreshold；多 KB 取最小值（任一库配宽松即尊重）；默认 9.0。 */
    private double resolveFaqThreshold(List<Long> kbIds) {
        double min = 10.0;
        boolean found = false;
        if (kbIds != null) {
            for (Long kbId : kbIds) {
                try {
                    var config = knowledgeBaseDomainService.getConfig(kbId);
                    if (config != null && config.getFaqPriorityThreshold() != null) {
                        double t = config.getFaqPriorityThreshold();
                        min = Math.min(min, Math.max(6.0, Math.min(10.0, t)));
                        found = true;
                    }
                } catch (RuntimeException ignore) {
                    // 单个 KB 配置读取失败，忽略
                }
            }
        }
        return found ? min : 9.0;
    }

    /** FAQ 直接回答的非流式响应：答案来自标准口径，不调用 LLM。 */
    private AskResponse buildFaqDirectResponse(AskCommand command,
                                               com.airag.application.faq.FaqMatchService.FaqMatch faqMatch,
                                               List<SearchHitVO> hits, long startMs) {
        SearchHitVO faqHit = faqMatchService.toHit(faqMatch);
        List<SearchHitVO> refs = Boolean.FALSE.equals(command.getNeedReferences())
                ? Collections.emptyList() : List.of(faqHit);
        String answer = faqMatch.faq().getAnswer() == null ? "" : faqMatch.faq().getAnswer();
        AskResponse response = new AskResponse(answer, refs, hits);
        // 答案来自权威 FAQ 口径，标记为成功（非 LLM 失败）；grounding 单列 faq_direct
        response.setLlmSuccess(true);
        response.setGroundingStatus("faq_direct");
        response.setCitations(Collections.emptyList());
        response.setCitationCoverage(0d);
        response.setProvenanceAvailable(false);
        response.setLlmModel("faq_direct");
        response.setAnswerSource("faq_direct");
        applyConfidence(response, answer, List.of(faqHit));
        appendHistory(command, command.getQuery(), answer);
        Long queryLogId = saveAskLog(command, refs, answer, null, "faq_direct", startMs);
        response.setQueryLogId(queryLogId);
        LOGGER.info("【FAQ直接回答】命中标准口径 | query={} | score={} | kbId={}",
            command.getQuery() == null ? "" : command.getQuery().substring(0, Math.min(command.getQuery().length(), 40)),
            faqMatch.score(), faqMatch.faq().getKbId());
        applyOutputDesensitization(response);
        return response;
    }

    /**
     * 对返回给用户的答案正文做输出脱敏（非流式出口统一收口）。
     *
     * <p>仅处理 response 中最终展示的 answer，不触碰落库的 query_log / 会话历史原文
     * （那是合规审计溯源用途，改写会破坏证据链）。脱敏器缺失时原样返回，保持向后兼容。</p>
     *
     * @param response 问答响应
     */
    private void applyOutputDesensitization(AskResponse response) {
        if (outputDesensitizer == null || response == null || response.getAnswer() == null) {
            return;
        }
        response.setAnswer(outputDesensitizer.apply(response.getAnswer()));
    }

    /** FAQ 优先增强：把命中的 FAQ 置于上下文最前（口径层先于文档）。
     * 命中数不超过 contextLimit；FAQ 服务缺失或异常时原样返回，不影响主链路。
     */
    private List<SearchHitVO> applyFaqBoost(String query, List<Long> kbIds,
                                            List<SearchHitVO> contextHits, int contextLimit) {
        if (faqMatchService == null || query == null || query.isBlank()) {
            return contextHits;
        }
        try {
            List<com.airag.application.faq.FaqMatchService.FaqMatch> faqMatches =
                    faqMatchService.match(query, kbIds);
            if (faqMatches.isEmpty()) {
                return contextHits;
            }
            List<SearchHitVO> boosted = new ArrayList<>();
            // FAQ 级 ACL：被显式 deny 的口径不得注入上下文。
            // 用 toHit 的 itemId（faq-<id>）作为身份标记，与过滤结果做交集。
            if (itemAclFilter != null) {
                List<SearchHitVO> allFaqHits = faqMatches.stream()
                        .map(faqMatchService::toHit).collect(java.util.stream.Collectors.toList());
                List<SearchHitVO> allowedFaqHits = itemAclFilter.filterFaqs(allFaqHits);
                Set<String> allowedIds = allowedFaqHits.stream()
                        .map(SearchHitVO::getItemId).collect(java.util.stream.Collectors.toSet());
                faqMatches = faqMatches.stream()
                        .filter(m -> allowedIds.contains("faq-" + m.faq().getId()))
                        .collect(java.util.stream.Collectors.toList());
            }
            // 最多用一半上下文位给 FAQ，避免完全挤掉文档证据
            int faqSlots = Math.max(1, contextLimit / 2);
            for (com.airag.application.faq.FaqMatchService.FaqMatch m : faqMatches) {
                if (boosted.size() >= faqSlots) {
                    break;
                }
                boosted.add(faqMatchService.toHit(m));
            }
            boosted.addAll(contextHits);
            LOGGER.info("【FAQ优先】注入FAQ上下文 | query={} | faqHits={}",
                query.substring(0, Math.min(query.length(), 40)), boosted.size() - contextHits.size());
            return boosted;
        } catch (RuntimeException e) {
            LOGGER.warn("【FAQ优先】增强失败，跳过 | reason={}", e.getMessage());
            return contextHits;
        }
    }

    /** 问答链默认上下文窗口：未显式指定 overrides.contextWindow 时按配置展开同节/相邻分块。 */
    private void applyDefaultContextWindow(SearchRequest request, AskCommand command) {
        if (defaultContextWindow > 0
                && (command.getSearchOverrides() == null || command.getSearchOverrides().getContextWindow() == null)) {
            request.setContextWindow(defaultContextWindow);
        }
    }

    /**
     * 统一上下文装配入口（非流式 /ask 与流式 /ask/stream 共用）。
     *
     * <p>顺序：内容指纹去重 → FAQ 优先注入 → 重叠去重 / 按文档限流 / token 预算。
     * 装配结果直接决定 [S1]..[Sn] 编号与引用溯源口径，因此两条链路必须一致。</p>
     */
    private List<SearchHitVO> buildContextHits(List<SearchHitVO> hits, AskCommand command) {
        int contextLimit = command.getContextLimit() != null ? command.getContextLimit() : 6;
        List<SearchHitVO> base = deduplicateByContent(hits, contextLimit);
        base = applyFaqBoost(command.getQuery(), command.getKbIds(), base, contextLimit);
        int maxCount = contextLimit + (faqMatchService != null ? Math.max(1, contextLimit / 2) : 0);
        ContextAssemblyService.Result result = ContextAssemblyService.assemble(base, maxCount,
                new ContextAssemblyService.Options(
                        contextTokenBudget, contextMaxPerItem, contextOverlapDedupEnabled));
        LOGGER.info("【上下文装配】候选={} | 保留={} | 单文档超限={} | 重叠剔除={} | 预算剔除={} | 估算tokens={} | 预算={}",
                base.size(), result.hits().size(), result.droppedByItemCap(),
                result.droppedByOverlap(), result.droppedByBudget(),
                result.estimatedTokens(), contextTokenBudget);
        return result.hits();
    }

    private List<SearchHitVO> deduplicateByContent(List<SearchHitVO> hits, int limit) {
        if (hits == null || hits.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> seenHashes = new LinkedHashSet<>();
        List<SearchHitVO> deduped = new ArrayList<>();
        for (SearchHitVO hit : hits) {
            String hash = contentFingerprint(hit);
            if (seenHashes.add(hash)) {
                deduped.add(hit);
                if (deduped.size() >= limit) {
                    break;
                }
            }
        }
        int skipped = hits.size() - deduped.size();
        if (skipped > 0) {
            LOGGER.info("【上下文去重】原始 {} 条 → 去重后 {} 条 | 跳过 {} 条重复内容",
                hits.size(), deduped.size(), skipped);
        }
        return deduped;
    }

    private boolean persistProvenance(Long queryLogId, AskCommand command, List<SearchHitVO> contextHits,
                                      AskResponse response) {
        try {
            AnswerProvenanceEntity provenance = new AnswerProvenanceEntity();
            provenance.setQueryLogId(queryLogId);
            provenance.setTraceId(TraceIdHolder.getOrCreate());
            provenance.setUserId(PermissionHelper.getCurrentUserId());
            provenance.setKbId(command.getKbIds() != null && !command.getKbIds().isEmpty()
                ? command.getKbIds().get(0) : null);
            provenance.setSchemaVersion("v1");
            provenance.setGroundingStatus(response.getGroundingStatus());
            provenance.setCitationCoverage(response.getCitationCoverage());
            provenance.setContextFingerprint(sha256(contextFingerprintText(contextHits)));
            provenance.setCitationsJson(JSONUtil.toJsonStr(response.getCitations()));

            List<AnswerProvenanceSourceEntity> sources = new ArrayList<>();
            for (AnswerCitationVO citation : response.getCitations()) {
                AnswerProvenanceSourceEntity source = new AnswerProvenanceSourceEntity();
                source.setCitationKey(citation.getCitationKey());
                source.setItemId(parseLong(citation.getItemId()));
                source.setChunkId(citation.getChunkId());
                source.setKbId(parseLong(citation.getKbId()));
                source.setRankNo(citation.getRank());
                source.setScore(citation.getScore());
                source.setValidity(Boolean.TRUE.equals(citation.getValid()) ? "valid" : "invalid");
                source.setContentFingerprint(sha256(citation.getSnippet() == null ? "" : citation.getSnippet()));
                // Descriptor is intentionally bounded and excludes full chunk bodies/configuration/secrets.
                java.util.Map<String, Object> descriptor = new java.util.LinkedHashMap<>();
                descriptor.put("title", citation.getTitle());
                descriptor.put("sourceType", citation.getSourceType());
                descriptor.put("sourceRef", citation.getSourceRef());
                descriptor.put("sourcePage", citation.getSourcePage());
                descriptor.put("cellRef", citation.getCellRef());
                descriptor.put("snippet", truncate(citation.getSnippet(), 500));
                source.setSourceDescriptorJson(JSONUtil.toJsonStr(descriptor));
                sources.add(source);
            }
            AnswerDiagnosticSnapshotEntity diagnostic = new AnswerDiagnosticSnapshotEntity();
            diagnostic.setQueryLogId(queryLogId);
            diagnostic.setSchemaVersion("v1");
            java.util.Map<String, Object> summary = new java.util.LinkedHashMap<>();
            summary.put("contextCount", contextHits == null ? 0 : contextHits.size());
            summary.put("citationCount", response.getCitations().size());
            summary.put("groundingStatus", response.getGroundingStatus());
            summary.put("citationCoverage", response.getCitationCoverage());
            summary.put("queryFingerprint", sha256(command.getQuery() == null ? "" : command.getQuery()));
            summary.put("kbIds", command.getKbIds());
            summary.put("note", "diagnostic snapshot is for investigation/comparison, not deterministic replay");
            String summaryJson = JSONUtil.toJsonStr(summary);
            diagnostic.setSummaryJson(summaryJson);
            diagnostic.setChecksum(sha256(summaryJson));
            answerProvenanceRepository.save(provenance, sources, diagnostic);
            queryLogRepository.updateProvenance(queryLogId, provenance.getId(), response.getGroundingStatus());
            return true;
        } catch (Exception e) {
            LOGGER.warn("Answer provenance persistence failed; answer remains available | traceId={} | reason={}",
                TraceIdHolder.getOrCreate(), e.getMessage());
            return false;
        }
    }

    private static Long parseLong(String value) {
        try { return value == null || value.isBlank() ? null : Long.valueOf(value); }
        catch (NumberFormatException ignored) { return null; }
    }

    /** 从表格 chunk 文本中提取单元格级引用标记 `[ref:Sheet!A1]`。 */
    static String extractCellRef(String snippet) {
        if (snippet == null || snippet.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\\[ref:([^\\]]{1,120})\\]").matcher(snippet);
        return m.find() ? m.group(1) : null;
    }

    private static String truncate(String value, int maxChars) {
        if (value == null || value.length() <= maxChars) return value;
        return value.substring(0, maxChars) + "…";
    }

    private static String contextFingerprintText(List<SearchHitVO> hits) {
        StringBuilder value = new StringBuilder();
        if (hits != null) {
            for (SearchHitVO hit : hits) {
                value.append(hit.getItemId()).append('|').append(hit.getChunkId()).append('|')
                    .append(hit.getSnippet() == null ? "" : hit.getSnippet()).append('\n');
            }
        }
        return value.toString();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** G4：提示词前缀短指纹（前 512 字符 SHA-256 前 16 位），仅用于解释缓存键变化，不落正文。 */
    static String promptPrefixFingerprint(String prompt) {
        if (prompt == null) {
            return "";
        }
        String prefix = prompt.length() > 512 ? prompt.substring(0, 512) : prompt;
        String digest = sha256(prefix);
        return digest.length() >= 16 ? digest.substring(0, 16) : digest;
    }

    /**
     * 计算内容的轻量指纹，用于去重比较。
     *
     * <p>取 snippet 前 200 字符归一化（去空白、转小写），
     * 相同指纹视为内容重复。</p>
     */
    private String contentFingerprint(SearchHitVO hit) {
        String snippet = hit.getSnippet();
        if (snippet == null || snippet.isEmpty()) {
            String title = hit.getTitle() != null ? hit.getTitle() : "";
            return "T:" + title.trim().toLowerCase().replaceAll("\\s+", " ");
        }
        String normalized = snippet.substring(0, Math.min(snippet.length(), 200))
            .trim()
            .toLowerCase()
            .replaceAll("\\s+", " ");
        return "S:" + normalized;
    }

    /** 原签名委托：非 LLM 路径（FAQ/拒答/仅检索）无缓存遥测。 */
    private Long saveAskLog(AskCommand command, List<SearchHitVO> hits, String answer,
                            Usage usage, String modelCode, long startMs) {
        return saveAskLog(command, hits, answer, usage, modelCode, startMs, null);
    }

    private Long saveAskLog(AskCommand command, List<SearchHitVO> hits, String answer,
                            Usage usage, String modelCode, long startMs, String promptPrefixFp) {
        try {
            int latencyMs = (int) (System.currentTimeMillis() - startMs);
            QueryLogEntity log = new QueryLogEntity();
            log.setTraceId(TraceIdHolder.getOrCreate());
            log.setUserId(PermissionHelper.getCurrentUserId());
            log.setQueryText(command.getQuery());
            log.setQueryType("ask");
            log.setKbId(command.getKbIds() != null && !command.getKbIds().isEmpty()
                ? command.getKbIds().get(0) : null);
            if (hits != null) {
                log.setResultCount(hits.size());
                List<String> itemIds = new ArrayList<>();
                List<String> chunkIds = new ArrayList<>();
                for (SearchHitVO hit : hits) {
                    if (hit.getItemId() != null) {
                        itemIds.add(hit.getItemId());
                    }
                    if (hit.getChunkId() != null && !hit.getChunkId().isBlank()) {
                        chunkIds.add(hit.getChunkId());
                    }
                }
                if (!itemIds.isEmpty()) {
                    log.setTopResultIds(toJsonArray(itemIds));
                }
                if (!chunkIds.isEmpty()) {
                    log.setTopChunkIds(toJsonArray(chunkIds));
                }
            } else {
                log.setResultCount(0);
            }
            log.setAnswerText(answer);
            log.setLatencyMs(latencyMs);
            // G4 缓存可观测：仅开启且走到 LLM 时落库；缓存状态以模型是否上报为准（此处 unreported）
            if (cacheTelemetryEnabled && usage != null) {
                log.setCallPurpose("answer");
                log.setCacheStatus("unreported");
                log.setPromptPrefixFp(promptPrefixFp);
            }
            // LLM 成本治理：token usage 与成本估算落库（usage 为空时仅记基础字段）
            if (usage != null && usage.getTotalTokens() != null) {
                long promptTokens = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
                long completionTokens = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
                log.setLlmModel(modelCode);
                log.setPromptTokens((int) promptTokens);
                log.setCompletionTokens((int) completionTokens);
                log.setTotalTokens(usage.getTotalTokens());
                try {
                    log.setLlmCost(llmCostProperties.estimateCost(modelCode, promptTokens, completionTokens));
                } catch (Exception costEx) {
                    LOGGER.debug("Failed to estimate llm cost", costEx);
                }
            }
            queryLogRepository.save(log);

            // 平台试用用量：仅 trial 模型 + 有用量时累加（失败静默，不影响问答主流程）
            recordTrialUsageIfNeeded(modelCode, usage);

            return log.getId();
        } catch (Exception e) {
            LOGGER.warn("Failed to save ask query log", e);
            return null;
        }
    }

    /** 平台试用模型 token 用量累加（仅 source=trial）。 */
    private void recordTrialUsageIfNeeded(String modelCode, Usage usage) {
        if (trialUsageRepository == null || trialModelRepository == null
                || modelCode == null || usage == null || usage.getTotalTokens() == null) {
            return;
        }
        try {
            com.airag.infrastructure.entity.ModelEntity model = trialModelRepository.findByCode(modelCode);
            if (model == null || !"trial".equals(model.getSource())) {
                return;
            }
            Long teamId = PermissionHelper.getCurrentUserTeamId();
            if (teamId == null) teamId = 0L;
            long prompt = usage.getPromptTokens() == null ? 0L : usage.getPromptTokens();
            long completion = usage.getCompletionTokens() == null ? 0L : usage.getCompletionTokens();
            trialUsageRepository.accumulate(teamId, model.getId(), model.getModelType(),
                    prompt, completion, usage.getTotalTokens());
        } catch (Exception e) {
            LOGGER.debug("Failed to record trial usage", e);
        }
    }

    /**
     * 将字符串列表转换为 JSON 数组字符串，用于写入 log_query JSON 列。
     * 不引入 Jackson 依赖，手动构建。
     */
    private String toJsonArray(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(items.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append("\"");
        }
        sb.append("]");
        return sb.toString();
    }

    /**
     * 知识库访问授权：把请求 kbIds 收敛到当前用户可见范围。
     *
     * <p>与 SearchUseCase 同口径：白名单 = public + member + owned − sensitive，
     * 由 {@link SearchPermissionFilterService#resolveAuthorizedKbIds} 统一计算。
     * 堵住"指定非成员 kbId"与"不传 kbIds 走全库"两类越权。管理员不受限。</p>
     */
    private void applyAuthorizationFilter(SearchRequest request) {
        SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        // 与 SearchUseCase 同口径：管理员仅在无应用范围声明时提前放行；跨系统代入声明 kb:
        // scope 时即便 admin 也走白名单收窄（N2），避免提前 return 绕过应用范围约束。
        if (filter.isAdmin() && !permissionFilterService.hasApplicationScope()) {
            return;
        }
        List<Long> requestedIds = request.getKnowledgeBaseIds();
        List<Long> authorizedIds = permissionFilterService.resolveAuthorizedKbIds(filter, requestedIds);
        boolean wasEmpty = requestedIds == null || requestedIds.isEmpty();
        request.setKnowledgeBaseIds(authorizedIds);
        LOGGER.info("【知识库授权】问答检索范围已收敛 | requested={} | authorized={} | mode={}",
                wasEmpty ? "<all>" : requestedIds.size(), authorizedIds.size(), wasEmpty ? "fill-visible" : "intersect");
    }

    /**
     * 将 SearchOverrides 的可选字段覆写到 SearchRequest。
     * 仅非 null 字段生效，null 字段保持 SearchDomainService 默认行为不变。
     */
    private void applySearchOverrides(SearchRequest request, SearchOverrides overrides) {
        if (overrides == null) {
            return;
        }
        if (overrides.getSearchMode() != null) {
            request.setSearchMode(overrides.getSearchMode());
        }
        if (overrides.getNeedRerank() != null) {
            request.setNeedRerank(overrides.getNeedRerank());
        }
        if (overrides.getVectorTopK() != null) {
            request.setVectorTopK(overrides.getVectorTopK());
        }
        if (overrides.getBm25TopK() != null) {
            request.setBm25TopK(overrides.getBm25TopK());
        }
        if (overrides.getTitleTopK() != null) {
            request.setTitleTopK(overrides.getTitleTopK());
        }
        if (overrides.getVectorWeight() != null) {
            request.setVectorWeight(overrides.getVectorWeight());
        }
        if (overrides.getBm25Weight() != null) {
            request.setBm25Weight(overrides.getBm25Weight());
        }
        if (overrides.getTitleWeight() != null) {
            request.setTitleWeight(overrides.getTitleWeight());
        }
        if (overrides.getEntityWeight() != null) {
            request.setEntityWeight(overrides.getEntityWeight());
        }
        if (overrides.getEntityTopK() != null) {
            request.setEntityTopK(overrides.getEntityTopK());
        }
        if (overrides.getTagWeight() != null) {
            request.setTagWeight(overrides.getTagWeight());
        }
        if (overrides.getTagTopK() != null) {
            request.setTagTopK(overrides.getTagTopK());
        }
        if (overrides.getRerankTopN() != null) {
            request.setRerankTopN(overrides.getRerankTopN());
        }
        if (overrides.getScoreThreshold() != null) {
            request.setScoreThreshold(overrides.getScoreThreshold());
        }
        if (overrides.getSearchIntent() != null) {
            request.setSearchIntent(overrides.getSearchIntent());
        }
        if (overrides.getQueryMode() != null) {
            request.setQueryMode(overrides.getQueryMode());
        }
        if (overrides.getIntent() != null) {
            request.setIntent(overrides.getIntent());
        }
        if (overrides.getFreshnessPreset() != null) {
            request.setFreshnessPreset(overrides.getFreshnessPreset());
        }
        if (overrides.getContextWindow() != null) {
            request.setContextWindow(overrides.getContextWindow());
        }
        if (overrides.getFilters() != null) {
            request.setFilters(overrides.getFilters());
        }
        if (overrides.getExclude() != null) {
            request.setExclude(overrides.getExclude());
        }
        if (overrides.getSortBy() != null) {
            request.setSortBy(overrides.getSortBy());
        }
        if (overrides.getRelationshipExpansion() != null) {
            request.setRelationshipExpansion(overrides.getRelationshipExpansion());
        }
        LOGGER.info("【问答】应用检索参数覆写 | searchMode={} | needRerank={} | wV={} wB={} wT={} wE={} wTag={} | vTopK={} bTopK={} tTopK={} eTopK={} tagTopK={} | rerankTopN={} | scoreThreshold={} | searchIntent={} | freshnessPreset={} | filters={} | exclude={} | relationshipExpansion={}",
                overrides.getSearchMode(), overrides.getNeedRerank(),
                overrides.getVectorWeight(), overrides.getBm25Weight(), overrides.getTitleWeight(),
                overrides.getEntityWeight(), overrides.getTagWeight(),
                overrides.getVectorTopK(), overrides.getBm25TopK(), overrides.getTitleTopK(),
                overrides.getEntityTopK(), overrides.getTagTopK(),
                overrides.getRerankTopN(), overrides.getScoreThreshold(),
                overrides.getSearchIntent(), overrides.getFreshnessPreset(),
                overrides.getFilters() != null ? overrides.getFilters().keySet() : null,
                overrides.getExclude() != null ? overrides.getExclude().keySet() : null,
                overrides.getRelationshipExpansion() != null
                        && Boolean.TRUE.equals(overrides.getRelationshipExpansion().getEnabled()));
    }
}
