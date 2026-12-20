package com.airag.application.faq;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.config.ApiKeyResolver;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * FAQ 问法生成器（反例问 + 相似问）。
 *
 * <p>为一条 FAQ 生成两类候选，均供人工确认后写入，绝不自动写库：</p>
 * <ul>
 *   <li>反例问：用户表达相反/不同意图、不应命中本条的短短语 → {@code negative_questions}；</li>
 *   <li>相似问：用户用不同说法表达同一意图、应命中本条的完整短问句 → {@code question_alias}。</li>
 * </ul>
 *
 * <p>关键约束来自匹配侧（见 FaqMatchService）：反例是 {@code normalizedQuery.contains(negative)}，
 * 必须是能作为子串出现的短短语（6~20 字）；相似问是双向 contains，需写成完整短问句（8~30 字）。
 * 约束写进各自 prompt，并在解析侧按不同上限截断。</p>
 *
 * <p>模型解析复用项目现成链路：KB 偏好模型 → 默认 LLM → ApiKeyResolver，
 * 与 {@code GraphImpactSummaryGenerator} / {@code AskUseCase} 一致，不新造轮子。</p>
 */
@Component
public class FaqNegativeGenerator {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqNegativeGenerator.class);

    private static final int MAX_SUGGESTIONS = 5;
    private static final int MAX_SUGGESTION_LEN = 24;
    private static final int MAX_ALIAS_LEN = 40;
    private static final int MAX_FIELD_LEN = 2000;

    private final ModelDomainService modelDomainService;
    private final KnowledgeBaseDomainService knowledgeBaseDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public FaqNegativeGenerator(ModelDomainService modelDomainService,
                                KnowledgeBaseDomainService knowledgeBaseDomainService,
                                ApiKeyResolver apiKeyResolver) {
        this.modelDomainService = modelDomainService;
        this.knowledgeBaseDomainService = knowledgeBaseDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** 生成结果：直接可用 / 不可用（含原因）。 */
    public static final class FaqNegativeSuggestion {
        private final List<String> negatives;
        private final String status;
        private final String warning;

        private FaqNegativeSuggestion(List<String> negatives, String status, String warning) {
            this.negatives = negatives;
            this.status = status;
            this.warning = warning;
        }

        public static FaqNegativeSuggestion generated(List<String> negatives) {
            return new FaqNegativeSuggestion(negatives, "llm_generated", null);
        }

        public static FaqNegativeSuggestion unavailable(String warning) {
            return new FaqNegativeSuggestion(List.of(), "unavailable", warning);
        }

        public List<String> getNegatives() { return negatives; }
        public String getStatus() { return status; }
        public String getWarning() { return warning; }
    }

    /** 相似问生成结果：直接可用 / 不可用（含原因）。 */
    public static final class FaqAliasSuggestion {
        private final List<String> aliases;
        private final String status;
        private final String warning;

        private FaqAliasSuggestion(List<String> aliases, String status, String warning) {
            this.aliases = aliases;
            this.status = status;
            this.warning = warning;
        }

        public static FaqAliasSuggestion generated(List<String> aliases) {
            return new FaqAliasSuggestion(aliases, "llm_generated", null);
        }

        public static FaqAliasSuggestion unavailable(String warning) {
            return new FaqAliasSuggestion(List.of(), "unavailable", warning);
        }

        public List<String> getAliases() { return aliases; }
        public String getStatus() { return status; }
        public String getWarning() { return warning; }
    }

    /** 生成反例问候选；任何异常都转成明确的不可用状态，不抛出、不写库。 */
    public FaqNegativeSuggestion suggest(Long kbId, String question, String questionAlias, String answer) {
        if (!StringUtils.hasText(question)) {
            return FaqNegativeSuggestion.unavailable("请先填写标准问，再生成反例问。");
        }
        try {
            OpenAiChatModel chatModel = resolveChatModel(kbId);
            if (chatModel == null) {
                return FaqNegativeSuggestion.unavailable("未配置可用的 LLM 模型，无法生成反例问。请先在模型管理中配置并启用 LLM。");
            }
            String prompt = buildPrompt(question, questionAlias, answer);
            String raw = ChatClient.builder(chatModel).build().prompt().user(prompt).call().content();
            List<String> negatives = parse(raw);
            if (negatives.isEmpty()) {
                return FaqNegativeSuggestion.unavailable("LLM 未返回有效的反例问，请重试或手工填写。");
            }
            LOGGER.info("【FAQ】AI生成反例成功 | kbId={} | count={}", kbId, negatives.size());
            return FaqNegativeSuggestion.generated(negatives);
        } catch (Exception e) {
            LOGGER.warn("【FAQ】AI生成反例失败 | kbId={} | reason={}", kbId, e.getMessage());
            return FaqNegativeSuggestion.unavailable("生成失败：" + e.getMessage());
        }
    }

    /** 生成相似问候选；任何异常都转成明确的不可用状态，不抛出、不写库。 */
    public FaqAliasSuggestion suggestAliases(Long kbId, String question, String answer) {
        if (!StringUtils.hasText(question)) {
            return FaqAliasSuggestion.unavailable("请先填写标准问，再生成相似问。");
        }
        try {
            OpenAiChatModel chatModel = resolveChatModel(kbId);
            if (chatModel == null) {
                return FaqAliasSuggestion.unavailable("未配置可用的 LLM 模型，无法生成相似问。请先在模型管理中配置并启用 LLM。");
            }
            String prompt = buildAliasPrompt(question, answer);
            String raw = ChatClient.builder(chatModel).build().prompt().user(prompt).call().content();
            List<String> aliases = parse(raw, MAX_ALIAS_LEN);
            if (aliases.isEmpty()) {
                return FaqAliasSuggestion.unavailable("LLM 未返回有效的相似问，请重试或手工填写。");
            }
            LOGGER.info("【FAQ】AI生成相似问成功 | kbId={} | count={}", kbId, aliases.size());
            return FaqAliasSuggestion.generated(aliases);
        } catch (Exception e) {
            LOGGER.warn("【FAQ】AI生成相似问失败 | kbId={} | reason={}", kbId, e.getMessage());
            return FaqAliasSuggestion.unavailable("生成失败：" + e.getMessage());
        }
    }

    /** 解析 KB 偏好模型 → 默认 LLM；无可用模型返回 null。 */
    private OpenAiChatModel resolveChatModel(Long kbId) {
        String modelCode = null;
        if (kbId != null) {
            try {
                KbConfigVO config = knowledgeBaseDomainService.getConfig(kbId);
                if (config != null && StringUtils.hasText(config.getLlmModel())) {
                    modelCode = config.getLlmModel().trim();
                }
            } catch (Exception e) {
                LOGGER.debug("【FAQ】读取KB模型偏好失败，回退默认LLM | kbId={}", kbId, e);
            }
        }
        final String selectedModelCode = modelCode;
        try {
            ModelVO model = null;
            if (StringUtils.hasText(selectedModelCode)) {
                model = modelDomainService.listByType("llm").stream()
                        .filter(candidate -> selectedModelCode.equals(candidate.getModelCode()))
                        .findFirst().orElse(null);
            }
            if (model == null) {
                model = modelDomainService.getDefaultByType("llm");
            }
            return model == null ? null : buildChatModel(model);
        } catch (Exception e) {
            LOGGER.warn("【FAQ】解析LLM模型失败", e);
            return null;
        }
    }

    private OpenAiChatModel buildChatModel(ModelVO model) {
        String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());
        OpenAIClient openAIClient = OpenAIOkHttpClient.builder()
                .baseUrl(model.getApiUrl())
                .apiKey(apiKey)
                .build();
        // Spring AI 2.1.0：流式实际走 options 的 baseUrl + apiKey，需配全
        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder()
                .baseUrl(model.getApiUrl())
                .apiKey(apiKey)
                .model(model.getModelCode())
                .temperature(0.3);
        if (model.getMaxTokens() != null) {
            options.maxTokens(Math.min(model.getMaxTokens(), 500));
        } else {
            options.maxTokens(500);
        }
        return OpenAiChatModel.builder()
                .openAiClient(openAIClient)
                .options(options.build())
                .build();
    }

    /** 用 StringBuilder 拼接，避免 String.format 与 JSON 示例花括号冲突。 */
    static String buildPrompt(String question, String questionAlias, String answer) {
        StringBuilder p = new StringBuilder();
        p.append("你是 FAQ 知识库运营助手。请为下面这条 FAQ 生成「反例问」。\n\n")
                .append("【反例问的定义】\n")
                .append("反例问不是这条 FAQ 的相似问法，而是「用户表达了相反或不同意图、因此不应该命中这条 FAQ」的短问法。\n")
                .append("系统规则：当用户提问『包含』某个反例问（忽略大小写、标点和空格）时，会直接剔除这条 FAQ。")
                .append("因此反例问必须是能作为子串出现在真实误问里的短短语（6~20 字），不要写完整长句。\n\n")
                .append("【正确示例】\n")
                .append("标准问「如何申请退款」、答案「支持 7 天无理由退款」→ 反例：[\"不支持退款吗\", \"退款要收费吗\", \"不能退吗\"]\n")
                .append("标准问「如何导出 Excel」、答案「支持导出 Excel」→ 反例：[\"不支持导出吗\", \"只能导出 PDF 吗\"]\n\n")
                .append("【错误示例，不要生成】\n")
                .append("- 「怎么退款」「如何退钱」是相似问，不是反例；\n")
                .append("- 与这条 FAQ 无关的闲聊；\n")
                .append("- 与答案不矛盾、仍应命中本条的说法。\n\n")
                .append("【本条 FAQ】\n")
                .append("标准问：").append(clip(question)).append('\n')
                .append("相似问：").append(clip(questionAlias)).append('\n')
                .append("答案：").append(clip(answer)).append("\n\n")
                .append("请只输出一个 JSON 数组，元素是 3~5 条反例问短语，不要输出任何其他文字、解释或 markdown 标记。")
                .append("例如：[\"不支持退款吗\", \"退款要收费吗\", \"不能退吗\"]");
        return p.toString();
    }

    /** 用 StringBuilder 拼接，避免 String.format 与 JSON 示例花括号冲突。 */
    static String buildAliasPrompt(String question, String answer) {
        StringBuilder p = new StringBuilder();
        p.append("你是 FAQ 知识库运营助手。请为下面这条 FAQ 生成「相似问」。\n\n")
                .append("【相似问的定义】\n")
                .append("相似问是用户用不同说法表达【同一意图】的问法，命中后应该返回这条 FAQ 的答案。\n")
                .append("系统规则：当用户提问与相似问完全相同、或两者互相包含（忽略大小写、标点和空格）时，会命中本条 FAQ。")
                .append("因此相似问要写成用户真实会说出的【完整短问句】（8~30 字），覆盖口语化表达、不同语序、简称与全称。\n\n")
                .append("【正确示例】\n")
                .append("标准问「如何申请退款」、答案「支持7天无理由退款」→ 相似问：[\"怎么退钱\", \"退款流程是什么\", \"申请退款需要多久\"]\n")
                .append("标准问「如何导出 Excel」、答案「支持导出 Excel」→ 相似问：[\"怎么下载表格\", \"能导出成 Excel 吗\", \"导出功能在哪\"]\n\n")
                .append("【错误示例，不要生成】\n")
                .append("- 「不支持退款吗」「退款要收费吗」是反例（相反意图），不是相似问；\n")
                .append("- 与这条 FAQ 答案无关的问题；\n")
                .append("- 直接照抄标准问、或与标准问只有标点差异的问法。\n\n")
                .append("【本条 FAQ】\n")
                .append("标准问：").append(clip(question)).append('\n')
                .append("答案：").append(clip(answer)).append("\n\n")
                .append("请只输出一个 JSON 数组，元素是 3~5 条相似问短问句，不要输出任何其他文字、解释或 markdown 标记。")
                .append("例如：[\"怎么退钱\", \"退款流程是什么\", \"申请退款需要多久\"]");
        return p.toString();
    }

    /** 从 LLM 原始输出提取反例列表（默认短短语上限）。 */
    static List<String> parse(String raw) {
        return parse(raw, MAX_SUGGESTION_LEN);
    }

    /** 从 LLM 原始输出提取列表：优先 JSON 数组，失败则按行/分号回退，去噪去重限长。 */
    static List<String> parse(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String text = raw.trim();
        // 去 markdown 代码围栏
        if (text.startsWith("```")) {
            int firstNl = text.indexOf('\n');
            if (firstNl >= 0) {
                text = text.substring(firstNl + 1);
            }
            int fence = text.lastIndexOf("```");
            if (fence >= 0) {
                text = text.substring(0, fence);
            }
            text = text.trim();
        }
        List<String> out = new ArrayList<>();
        int lb = text.indexOf('[');
        int rb = text.lastIndexOf(']');
        if (lb >= 0 && rb > lb) {
            try {
                JSONArray arr = JSONUtil.parseArray(text.substring(lb, rb + 1));
                for (Object o : arr) {
                    if (o != null) {
                        addNormalized(out, o.toString(), maxLen);
                    }
                }
            } catch (RuntimeException ignored) {
                // 回退到按行拆分
            }
        }
        if (out.isEmpty()) {
            for (String part : text.split("[\\r\\n;；]+")) {
                addNormalized(out, part, maxLen);
            }
        }
        return out.stream().distinct().limit(MAX_SUGGESTIONS).toList();
    }

    private static void addNormalized(List<String> out, String value, int maxLen) {
        if (value == null) {
            return;
        }
        String v = value.trim()
                .replaceAll("^\\s*[-*•]\\s*", "")
                .replaceAll("^\\s*\\d+[.、)]\\s*", "")
                .replaceAll("^[\"'`]|[\"'`]$", "")
                .trim();
        if (v.isEmpty()) {
            return;
        }
        if (v.length() > maxLen) {
            v = v.substring(0, maxLen);
        }
        out.add(v);
    }

    private static String clip(String value) {
        if (!StringUtils.hasText(value)) {
            return "（无）";
        }
        String v = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (v.length() > MAX_FIELD_LEN) {
            v = v.substring(0, MAX_FIELD_LEN) + "…";
        }
        return v.toLowerCase(Locale.ROOT).equals("null") ? "（无）" : v;
    }
}
