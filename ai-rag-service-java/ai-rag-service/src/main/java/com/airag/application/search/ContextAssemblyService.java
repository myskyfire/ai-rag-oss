package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 召回证据上下文装配：在送入 LLM 之前收敛检索结果，保证上下文既完整又不膨胀。
 *
 * <p>只做检索层后处理，不改索引链路、不调用模型，异常安全（纯函数）。
 * 与 {@code SearchDomainService.applyContextWindow} 配合：后者展开同节/相邻分块，
 * 本服务负责去除展开产生的重复片段、限制单文档占比并控制总 token 预算。</p>
 *
 * <p>三项约束按序生效：</p>
 * <ol>
 *   <li><b>按文档限流</b>：同一 itemId 最多保留 {@code maxPerItem} 条，避免单篇长文档霸占上下文；</li>
 *   <li><b>重叠去重</b>：识别上下文窗口展开产生的重复分块（段级 + 前缀/后缀级），
 *       裁剪重复部分而非简单丢弃整条；</li>
 *   <li><b>token 预算</b>：按中文 ≈1 token/字、ASCII ≈1 token/4 字符估算，
 *       超预算时优先裁剪尾部正文；保证至少返回 1 条证据，不出现「有命中却空上下文」。</li>
 * </ol>
 *
 * <p>返回的 hit 为浅拷贝，原始检索证据列表（含引用溯源所需的完整 snippet）不被修改。</p>
 */
public final class ContextAssemblyService {

    /** 上下文窗口展开各分块之间的分隔符，与 SearchDomainService.applyContextWindow 保持一致。 */
    private static final String CHUNK_SEPARATOR = "\n---\n";
    /** 判定为重叠的最小归一化字符数（低于此值可能是通用套话，避免误裁）。 */
    private static final int MIN_OVERLAP_CHARS = 80;
    /** 判定为「被完全包含」的最小归一化字符数。 */
    private static final int MIN_CONTAINED_CHARS = 40;
    /** 截断尾部时追加的提示标记。 */
    private static final String TRUNCATED_MARKER = "…[上下文已按预算截断]";

    private ContextAssemblyService() {
    }

    public record Options(int tokenBudget, int maxPerItem, boolean overlapDedupEnabled) {
        public static Options defaults() {
            return new Options(6000, 3, true);
        }
    }

    public record Result(List<SearchHitVO> hits,
                         int droppedByItemCap,
                         int droppedByOverlap,
                         int droppedByBudget,
                         int estimatedTokens) {
    }

    /**
     * 按给定约束装配上下文。
     *
     * @param hits  按相关度降序排列的候选命中
     * @param limit 最多保留条数
     * @param options 装配约束；null 时使用默认值
     */
    public static Result assemble(List<SearchHitVO> hits, int limit, Options options) {
        if (hits == null || hits.isEmpty() || limit <= 0) {
            return new Result(Collections.emptyList(), 0, 0, 0, 0);
        }
        Options opt = options == null ? Options.defaults() : options;
        int budget = opt.tokenBudget() > 0 ? opt.tokenBudget() : Integer.MAX_VALUE;
        int maxPerItem = opt.maxPerItem() > 0 ? opt.maxPerItem() : Integer.MAX_VALUE;

        List<SearchHitVO> accepted = new ArrayList<>();
        List<String> selectedNormalized = new ArrayList<>();
        Map<String, Integer> perItemCount = new HashMap<>();
        int usedTokens = 0;
        int droppedByItemCap = 0;
        int droppedByOverlap = 0;
        int droppedByBudget = 0;

        for (SearchHitVO raw : hits) {
            if (raw == null || accepted.size() >= limit) {
                continue;
            }
            String itemKey = itemKey(raw);
            if (itemKey != null && perItemCount.getOrDefault(itemKey, 0) >= maxPerItem) {
                droppedByItemCap++;
                continue;
            }
            SearchHitVO copy = raw.copy();
            String snippet = copy.getSnippet() == null ? "" : copy.getSnippet();
            if (opt.overlapDedupEnabled()) {
                String deduped = removeOverlap(snippet, selectedNormalized);
                if (deduped == null) {
                    droppedByOverlap++;
                    continue;
                }
                snippet = deduped;
            }
            String normalized = normalize(snippet);

            int overhead = estimateTokens(copy.getTitle()) + estimateTokens(copy.getContextLabel());
            int snippetTokens = estimateTokens(snippet);
            int candidateTokens = overhead + snippetTokens;
            String finalSnippet = snippet;

            if (usedTokens + candidateTokens > budget) {
                int remaining = budget - usedTokens - overhead;
                // 首条证据即便超预算也保留，避免有命中却送入空上下文；
                // 后续证据若剩余预算不足以承载有效正文则跳过。
                if (accepted.isEmpty() || remaining >= MIN_CONTAINED_CHARS) {
                    String trimmed = trimToTokenBudget(snippet, remaining);
                    if (trimmed == null) {
                        droppedByBudget++;
                        continue;
                    }
                    finalSnippet = trimmed;
                    candidateTokens = overhead + estimateTokens(trimmed);
                } else {
                    droppedByBudget++;
                    continue;
                }
            }

            copy.setSnippet(finalSnippet);
            if (finalSnippet.length() != (raw.getSnippet() == null ? 0 : raw.getSnippet().length())) {
                copy.setSnippetLength(finalSnippet.length());
                if (copy.getMetadata() == null) {
                    copy.setMetadata(new HashMap<>());
                }
                Map<String, Object> assembly = new HashMap<>();
                assembly.put("overlapDedup", opt.overlapDedupEnabled());
                assembly.put("snippetTrimmed", true);
                assembly.put("originalSnippetLength", raw.getSnippet() == null ? 0 : raw.getSnippet().length());
                copy.getMetadata().put("contextAssembly", assembly);
            }
            accepted.add(copy);
            selectedNormalized.add(normalize(finalSnippet));
            usedTokens += candidateTokens;
            if (itemKey != null) {
                perItemCount.merge(itemKey, 1, Integer::sum);
            }
        }
        return new Result(accepted, droppedByItemCap, droppedByOverlap, droppedByBudget, usedTokens);
    }

    /** 空/未知 itemId 不参与按文档限流（如 web:N、FAQ 或历史无 itemId 数据）。 */
    private static String itemKey(SearchHitVO hit) {
        String itemId = hit.getItemId();
        return itemId == null || itemId.isBlank() ? null : itemId;
    }

    /**
     * 去除与已选上下文重叠的内容。
     *
     * @return 去重后的 snippet；null 表示整条已被已选上下文覆盖，应跳过该 hit
     */
    static String removeOverlap(String snippet, List<String> selectedNormalized) {
        if (snippet == null || snippet.isEmpty() || selectedNormalized.isEmpty()) {
            return snippet;
        }
        String current = snippet;
        // 1) 段级去重：上下文窗口展开用 \n---\n 拼接各分块，逐段剔除已选内容
        if (current.contains(CHUNK_SEPARATOR)) {
            String[] parts = current.split(java.util.regex.Pattern.quote(CHUNK_SEPARATOR), -1);
            StringBuilder unique = new StringBuilder();
            for (String part : parts) {
                String body = stripChunkMarker(part);
                if (body.isBlank()) {
                    continue;
                }
                String norm = normalize(body);
                if (norm.length() >= MIN_CONTAINED_CHARS && isContained(norm, selectedNormalized)) {
                    continue;
                }
                if (unique.length() > 0) {
                    unique.append(CHUNK_SEPARATOR);
                }
                unique.append(part.strip());
            }
            if (unique.length() == 0) {
                return null;
            }
            current = unique.toString();
        }

        // 2) 整段包含判定：展开后的内容整体落在已选上下文里
        String norm = normalize(current);
        if (norm.length() >= MIN_CONTAINED_CHARS && isContained(norm, selectedNormalized)) {
            return null;
        }
        if (norm.length() < MIN_CONTAINED_CHARS) {
            return current;
        }

        // 3) 前缀/后缀重叠裁剪：相邻窗口常见「上一条尾部 == 下一条头部」
        int prefix = longestCommonPrefixLength(norm, selectedNormalized);
        if (prefix >= MIN_OVERLAP_CHARS) {
            current = cutPrefixByNormalizedLength(current, prefix);
        }
        int suffix = longestCommonSuffixLength(normalize(current), selectedNormalized);
        if (suffix >= MIN_OVERLAP_CHARS) {
            current = cutSuffixByNormalizedLength(current, suffix);
        }
        String finalNorm = normalize(current);
        if (finalNorm.length() < MIN_CONTAINED_CHARS
                || (finalNorm.length() >= MIN_CONTAINED_CHARS && isContained(finalNorm, selectedNormalized))) {
            return null;
        }
        return current;
    }

    private static boolean isContained(String norm, List<String> selectedNormalized) {
        for (String selected : selectedNormalized) {
            if (selected != null && selected.contains(norm)) {
                return true;
            }
        }
        return false;
    }

    private static int longestCommonPrefixLength(String norm, List<String> selectedNormalized) {
        int best = 0;
        for (String selected : selectedNormalized) {
            if (selected == null) continue;
            int max = Math.min(norm.length(), selected.length());
            int i = 0;
            while (i < max && norm.charAt(i) == selected.charAt(i)) i++;
            best = Math.max(best, i);
        }
        return best;
    }

    private static int longestCommonSuffixLength(String norm, List<String> selectedNormalized) {
        int best = 0;
        for (String selected : selectedNormalized) {
            if (selected == null) continue;
            int max = Math.min(norm.length(), selected.length());
            int i = 0;
            while (i < max && norm.charAt(norm.length() - 1 - i) == selected.charAt(selected.length() - 1 - i)) i++;
            best = Math.max(best, i);
        }
        return best;
    }

    /** 归一化只去空白、转小写，保证归一化下标能逐字符映射回原始 snippet。 */
    static String normalize(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static String stripChunkMarker(String part) {
        StringBuilder sb = new StringBuilder();
        for (String line : part.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("【命中分块") || trimmed.startsWith("[上下文分块")) {
                continue;
            }
            sb.append(trimmed);
        }
        return sb.toString();
    }

    private static String cutPrefixByNormalizedLength(String raw, int normalizedChars) {
        int seen = 0;
        for (int i = 0; i < raw.length(); i++) {
            if (!Character.isWhitespace(raw.charAt(i))) {
                if (seen == normalizedChars) {
                    return raw.substring(i).stripLeading();
                }
                seen++;
            }
        }
        return "";
    }

    private static String cutSuffixByNormalizedLength(String raw, int normalizedChars) {
        int seen = 0;
        for (int i = raw.length() - 1; i >= 0; i--) {
            if (!Character.isWhitespace(raw.charAt(i))) {
                if (seen == normalizedChars) {
                    return raw.substring(0, i + 1).stripTrailing();
                }
                seen++;
            }
        }
        return "";
    }

    /**
     * 按 token 预算二分裁剪正文，保留开头最相关的内容并附截断提示。
     *
     * @param remainingTokens 可用于正文的 token 预算（已扣除标题与标签）
     * @return 裁剪后的正文；预算过小无法保留有效正文时返回 null
     */
    static String trimToTokenBudget(String snippet, int remainingTokens) {
        if (snippet == null || remainingTokens < MIN_CONTAINED_CHARS) {
            return null;
        }
        int overhead = estimateTokens(TRUNCATED_MARKER);
        if (estimateTokens(snippet) + overhead <= remainingTokens) {
            return snippet;
        }
        int lo = 0, hi = snippet.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (estimateTokens(snippet.substring(0, mid)) + overhead <= remainingTokens) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        if (lo < MIN_CONTAINED_CHARS) {
            return null;
        }
        return snippet.substring(0, lo).stripTrailing() + TRUNCATED_MARKER;
    }

    /** 轻量 token 估算：CJK 约 1 token/字，其余约 1 token/4 字符。 */
    static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int cp : text.codePoints().toArray()) {
            if ((cp >= 0x4E00 && cp <= 0x9FFF)
                    || (cp >= 0x3400 && cp <= 0x4DBF)
                    || (cp >= 0x3000 && cp <= 0x303F)
                    || (cp >= 0xFF00 && cp <= 0xFFEF)) {
                cjk++;
            } else {
                other++;
            }
        }
        return cjk + (other + 3) / 4;
    }
}
