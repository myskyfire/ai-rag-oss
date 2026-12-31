package com.airag.application.search;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.EvidenceConflictVO;
import com.airag.domain.search.vo.SearchHitVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 开放式证据冲突检测与标注。
 *
 * <p>补的是此前只有「受控声明式冲突」（ext_attrs.conflictsWith / supersedes → 维护工单）
 * 与权威源裁决、缺少跨文档语义矛盾识别的缺口。分两层，均 fail-open：</p>
 * <ul>
 *   <li><b>内置层（默认开）</b>：向问答 Prompt 注入冲突处理约束，要求上下文出现矛盾时
 *       显式列出冲突并分别引用双方标记，不得择一断言；答案生成后确定性识别显式冲突表述，
 *       回传结构化 {@code evidenceConflicts} 与 {@code conflictWarning}。零额外 LLM 成本。</li>
 *   <li><b>精检层（默认关，{@code rag.answer.conflict-detect-enabled=true} 开启）</b>：
 *       在生成答案前额外调用一次轻量 LLM，对截断后的 top-N 证据做冲突对判定，
 *       把已识别的冲突对注入主 Prompt 并在响应中回传。额外一次调用，按场景按需开启。</li>
 * </ul>
 *
 * <p>语义边界：本组件识别的是「上下文证据之间是否存在矛盾」以及「答案是否显式标注了冲突」，
 * 不替代事实验证，也不保证穷尽所有隐含矛盾。</p>
 */
@Component
public class EvidenceConflictDetector {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvidenceConflictDetector.class);

    private static final Pattern MARKER_PATTERN = Pattern.compile("\\[S?(\\d+)\\]", Pattern.CASE_INSENSITIVE);
    /** LLM 输出的标记 token 可能带或不带方括号，如 S1 / [S1] / 1。 */
    private static final Pattern TOKEN_INDEX_PATTERN = Pattern.compile("^\\[?S?(\\d+)\\]?$", Pattern.CASE_INSENSITIVE);

    /** 明确的冲突表述；避免把普通「不同」「变化」误判为冲突。 */
    private static final Pattern CONFLICT_DECLARATION = Pattern.compile(
            "(存在冲突|相互矛盾|互相矛盾|说法不一|口径不一致|版本冲突|结论不一致|存在分歧|"
                    + "矛盾之处|不一致|相冲突|conflict(?:ing|s)?|contradict(?:s|ory|ion)?|inconsistent|discrepanc(?:y|ies))",
            Pattern.CASE_INSENSITIVE);

    /** 内置冲突处理约束：默认开启，零额外成本。 */
    @Value("${rag.answer.conflict-prompt-enabled:true}")
    private boolean promptEnabled = true;

    /** 独立轻量复核：默认关闭，避免每次问答翻倍 LLM 调用成本。 */
    @Value("${rag.answer.conflict-detect-enabled:false}")
    private boolean detectEnabled = false;

    /** 复核输入每片段最大字符数，控制 token 成本。 */
    @Value("${rag.answer.conflict-detect.max-chars:320}")
    private int maxChars = 320;

    /** 复核最多送入的上下文条数。 */
    @Value("${rag.answer.conflict-detect.max-hits:6}")
    private int maxHits = 6;

    public boolean isPromptEnabled() { return promptEnabled; }
    public boolean isDetectEnabled() { return detectEnabled; }
    public boolean isActive() { return promptEnabled || detectEnabled; }

    /** 注入问答 Prompt 的冲突处理约束；关闭时返回空串。 */
    public String promptInstruction(boolean citationsEnabled) {
        if (!promptEnabled) {
            return "";
        }
        String marker = citationsEnabled ? "[S#]" : "[#]";
        return " If two or more supplied context passages state conflicting facts, values, dates, "
                + "or conclusions on the same subject, explicitly call out the conflict and cite each "
                + "conflicting passage with its own marker such as " + marker + ". Do not silently "
                + "pick one side as the sole answer, and do not merge contradictory statements into "
                + "a seemingly consistent one. If no conflict exists, answer normally.";
    }

    /**
     * 独立轻量 LLM 复核：只输出 JSON 冲突对，失败一律 fail-open 返回空列表。
     *
     * @param query             用户问题
     * @param contextHits       已完成 ACL 过滤与去重的上下文（有序）
     * @param chatModel         当前解析出的 LLM 模型
     * @param citationsEnabled  是否使用 [S#] 标记
     * @return 冲突标注列表；未启用或证据不足时为空列表
     */
    public List<EvidenceConflictVO> detect(String query, List<SearchHitVO> contextHits,
                                           OpenAiChatModel chatModel, boolean citationsEnabled) {
        if (!detectEnabled || chatModel == null || contextHits == null || contextHits.size() < 2) {
            return Collections.emptyList();
        }
        try {
            int limit = Math.min(contextHits.size(), Math.max(2, maxHits));
            StringBuilder context = new StringBuilder();
            for (int i = 0; i < limit; i++) {
                SearchHitVO hit = contextHits.get(i);
                String title = hit.getTitle() == null ? "" : hit.getTitle();
                String snippet = hit.getSnippet() == null ? "" : hit.getSnippet();
                if (snippet.length() > maxChars) {
                    snippet = snippet.substring(0, maxChars);
                }
                context.append(citationsEnabled ? "[S" : "[").append(i + 1).append("] ")
                        .append(title).append("\n").append(snippet).append("\n\n");
            }
            String prompt = "You are checking whether evidence passages contradict each other. "
                    + "Compare only the numbered passages below regarding the user's question.\n\n"
                    + context
                    + "Question: " + (query == null ? "" : query) + "\n"
                    + "Return ONLY a JSON object with key \"conflicts\", an array of objects with "
                    + "\"markers\" (array of 2 distinct passage numbers, e.g. [\"S1\",\"S3\"] or "
                    + "[\"1\",\"3\"] depending on the passage labels above) and \"reason\" "
                    + "(short factual description of the contradiction, no passage text). "
                    + "If there is no clear contradiction, return {\"conflicts\":[]}.\nJSON:";
            String raw = ChatClient.builder(chatModel).build().prompt(prompt).call().content();
            return parseConflicts(raw, limit, citationsEnabled);
        } catch (RuntimeException e) {
            LOGGER.warn("【证据冲突复核】调用失败，fail-open 不阻断问答 | reason={}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 解析复核 JSON；严格校验标记范围、去重与自冲突，非法输出全部忽略。 */
    public List<EvidenceConflictVO> parseConflicts(String raw, int hitCount, boolean citationsEnabled) {
        if (raw == null || raw.isBlank() || hitCount < 2) {
            return Collections.emptyList();
        }
        try {
            String json = extractJsonObject(raw);
            if (json == null) {
                return Collections.emptyList();
            }
            JSONObject root = JSONUtil.parseObj(json);
            JSONArray array = root.getJSONArray("conflicts");
            if (array == null || array.isEmpty()) {
                return Collections.emptyList();
            }
            List<EvidenceConflictVO> result = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            String prefix = citationsEnabled ? "S" : "";
            for (int i = 0; i < array.size() && result.size() < 10; i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) {
                    continue;
                }
                JSONArray markersJson = item.getJSONArray("markers");
                if (markersJson == null || markersJson.size() < 2) {
                    continue;
                }
                Set<Integer> indices = new LinkedHashSet<>();
                for (int j = 0; j < markersJson.size(); j++) {
                    Integer idx = parseMarkerIndex(markersJson.getStr(j), hitCount);
                    if (idx != null) {
                        indices.add(idx);
                    }
                }
                if (indices.size() < 2) {
                    continue;
                }
                List<String> markers = new ArrayList<>();
                String key = new ArrayList<>(indices).toString();
                if (!seen.add(key)) {
                    continue;
                }
                for (Integer idx : indices) {
                    markers.add("[" + prefix + idx + "]");
                }
                String reason = item.getStr("reason");
                if (reason != null && reason.length() > 300) {
                    reason = reason.substring(0, 300);
                }
                result.add(new EvidenceConflictVO(markers, reason, EvidenceConflictVO.SOURCE_LLM_REVIEW));
            }
            return result;
        } catch (RuntimeException e) {
            LOGGER.warn("【证据冲突复核】解析输出失败，fail-open | reason={}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 合并精检结果与答案中的显式冲突表述，产出最终标注。
     * 未启用任何检测时返回空列表（不改变既有响应）。
     */
    public List<EvidenceConflictVO> annotate(String answer, List<EvidenceConflictVO> detected) {
        if (!promptEnabled && !detectEnabled) {
            return Collections.emptyList();
        }
        List<EvidenceConflictVO> result = new ArrayList<>();
        if (detected != null) {
            result.addAll(detected);
        }
        if (answer != null && CONFLICT_DECLARATION.matcher(answer).find()) {
            List<String> markers = extractMarkers(answer);
            result.add(new EvidenceConflictVO(
                    markers.size() >= 2 ? markers : Collections.emptyList(),
                    "答案显式指出上下文证据之间存在不一致，请核对引用来源后使用。",
                    EvidenceConflictVO.SOURCE_ANSWER_DECLARED));
        }
        return result;
    }

    /** 提取答案中出现的引用标记（保序去重）。 */
    public List<String> extractMarkers(String answer) {
        if (answer == null || answer.isBlank()) {
            return Collections.emptyList();
        }
        Set<String> markers = new LinkedHashSet<>();
        Matcher m = MARKER_PATTERN.matcher(answer);
        while (m.find()) {
            markers.add("[" + m.group(0).substring(1, m.group(0).length() - 1).toUpperCase(Locale.ROOT) + "]");
        }
        return new ArrayList<>(markers);
    }

    /** 冲突对提示段：注入主 Prompt，要求答案显式标注已识别的冲突。 */
    public String detectedConflictInstruction(List<EvidenceConflictVO> conflicts) {
        if (conflicts == null || conflicts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" Detected evidence conflicts that MUST be explicitly noted: ");
        for (EvidenceConflictVO c : conflicts) {
            sb.append(c.getMarkers()).append(" (").append(c.getReason() == null ? "contradictory claims" : c.getReason())
                    .append("); ");
        }
        return sb.append("Cite both sides and do not assert only one side.").toString();
    }

    private static Integer parseMarkerIndex(String token, int hitCount) {
        if (token == null) {
            return null;
        }
        Matcher m = TOKEN_INDEX_PATTERN.matcher(token.trim());
        if (!m.find()) {
            return null;
        }
        try {
            int idx = Integer.parseInt(m.group(1));
            return idx >= 1 && idx <= hitCount ? idx : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String extractJsonObject(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        return start >= 0 && end > start ? raw.substring(start, end + 1) : null;
    }
}
