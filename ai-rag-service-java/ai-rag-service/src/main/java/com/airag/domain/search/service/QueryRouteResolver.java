package com.airag.domain.search.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 查询分档路由（阶段 1）。
 *
 * <p>把查询分成三档，且<b>不依赖 LLM</b>：</p>
 * <ul>
 *   <li>{@code L0}：单跳直接检索，保持原链路；</li>
 *   <li>{@code L1}：否定/排除类查询，检索空间扩大后做对比锚点与排除词抑制；</li>
 *   <li>{@code L2}：多跳查询，拆成 2-3 个子问题并行召回后做 RRF 融合。</li>
 * </ul>
 *
 * <p>调用方可通过 {@code queryMode=L0|L1|L2|EXPERT|AUTO} 显式覆盖路由，供 A/B 评测和问题定位使用。
 * 显式档位只影响检索编排，不改变权限过滤与结果裁剪口径。</p>
 *
 * <p>{@code EXPERT}（L3 专家模式）只认显式 opt-in，<b>不进 AUTO 自动路由</b>——
 * 证据追链会触发额外的定向召回，成本更高，必须由调用方按需开启（默认关闭开关在
 * SearchDomainService 侧）。非法值仍按 AUTO 处理。</p>
 */
public final class QueryRouteResolver {

    public QueryRouteResolver() {
    }

    public enum Tier {
        L0, L1, L2, L3
    }

    public record Decision(Tier tier,
                           boolean negation,
                           List<String> negativeTerms,
                           Set<String> contrastAnchors,
                           List<String> subQueries,
                           String reason) {
    }

    private static final Pattern NEGATION_MARKER = Pattern.compile(
            "不要返回|不返回|不应返回|不应命中|不要命中|不包含|不含|排除|"
                    + "不作为|不支持|不建议|一期不|废弃|不再使用|默认关闭|二期增强|修复补记");

    private static final Pattern NEGATIVE_PHRASE = Pattern.compile(
            "(?:不要返回|不返回|不应返回|不应命中|不要命中|排除|不包含|不含)([^，。；：（）()？?、,]+)");

    private static final Pattern TAIL_AFTER_SPLIT = Pattern.compile("(?:分别|各自)(.+)$");

    private static final Pattern CONNECTIVE = Pattern.compile("以及|和|与|及|、|，|,|；|;");

    private static final Pattern TRAILING_NOUN = Pattern.compile("(章节|部分|内容|描述|效果|方式|实现|做法|素材|取值|值|项)$");

    private static final Pattern LEADING_MODIFIER = Pattern.compile("^(当前|现有|已|一期)");

    /** 语义对比锚点：命中这些词才更可能属于用户真正要找的“否定侧”证据。 */
    private static final List<String> CONTRAST_ANCHOR_WORDS = List.of(
            "废弃", "不再使用", "不作为", "不支持", "不建议", "默认关闭", "二期增强", "修复补记", "P0", "表格", "代码素材", "双11");

    /**
     * 解析档位。显式档位优先；非法值按 AUTO 处理，避免评测脚本传错值导致 500。
     */
    public static Decision resolve(String rawQuery, String requestedMode) {
        String query = rawQuery == null ? "" : rawQuery.strip();
        Tier explicit = parseTier(requestedMode);
        if (explicit != null) {
            boolean negation = explicit != Tier.L0 && NEGATION_MARKER.matcher(query).find();
            // L2/L3 都可带子问题：L2 用于多跳基线，L3 用于追链种子（不作为基线编排）
            boolean useSubQueries = explicit == Tier.L2 || explicit == Tier.L3;
            String reasonTier = explicit == Tier.L3 ? "EXPERT" : explicit.name();
            return new Decision(explicit, negation,
                    negation ? negativeTerms(query) : List.of(),
                    negation ? contrastAnchors(query) : Set.of(),
                    useSubQueries ? decompose(query) : List.of(),
                    "explicit:" + reasonTier);
        }

        boolean negation = NEGATION_MARKER.matcher(query).find();
        List<String> subQueries = decompose(query);
        // 否定类查询优先 L1：多轮子问题召回会把「不要返回 X」里的 X 重新带回候选池，
        // 阶段 0 评测也显示排干扰是该维度的唯一瓶颈。
        boolean multihop = !negation && subQueries.size() >= 2
                && (query.length() >= 10 || query.contains("分别") || query.contains("各自"));
        Tier tier = negation ? Tier.L1 : (multihop ? Tier.L2 : Tier.L0);
        String reason = negation ? "negation-marker" : (multihop ? "multi-clause" : "single-intent");
        return new Decision(tier, negation,
                negation ? negativeTerms(query) : List.of(),
                negation ? contrastAnchors(query) : Set.of(),
                multihop ? subQueries : List.of(),
                reason);
    }

    private static Tier parseTier(String requestedMode) {
        if (requestedMode == null || requestedMode.isBlank()) {
            return null;
        }
        String mode = requestedMode.trim().toUpperCase();
        // L3 专家模式对外取值是 EXPERT（与 queryMode 一致），映射到内部档位 Tier.L3
        if ("EXPERT".equals(mode)) {
            return Tier.L3;
        }
        try {
            return Tier.valueOf(mode);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 规则式问题拆分：只拆「A 和 B 分别……」这类显式并列，不调用 LLM。
     *
     * <p>返回的每条子问题都保留原句的问法尾巴（如“分别做什么”“是什么”），
     * 并在必要时补上从首个子句抽取的主语，避免“支持的模型”这类悬空短语丢失上下文。</p>
     */
    static List<String> decompose(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return List.of();
        }
        String query = rawQuery.strip().replace("？", "").replace("?", "");
        String tail = "";
        Matcher tailMatcher = TAIL_AFTER_SPLIT.matcher(query);
        if (tailMatcher.find()) {
            tail = tailMatcher.group(1).strip();
            query = query.substring(0, tailMatcher.start()).strip();
        } else if (query.endsWith("是什么")) {
            tail = "是什么";
            query = query.substring(0, query.length() - tail.length()).strip();
        }

        String[] rawParts = CONNECTIVE.split(query);
        List<String> parts = new ArrayList<>();
        for (String rawPart : rawParts) {
            String part = rawPart.strip();
            if (part.length() >= 2) {
                parts.add(part);
            }
        }
        if (parts.size() < 2) {
            return List.of();
        }

        String subject = "";
        int firstDe = parts.get(0).indexOf('的');
        if (firstDe > 2 && firstDe < parts.get(0).length() - 1) {
            subject = parts.get(0).substring(0, firstDe).strip();
        }

        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String part : parts) {
            String subQuery = part;
            if (!subject.isBlank() && !part.contains(subject)) {
                subQuery = subject + part;
            }
            if (!tail.isBlank() && !subQuery.contains(tail)) {
                subQuery = subQuery + tail;
            }
            if (subQuery.length() >= 2) {
                result.add(subQuery);
            }
            if (result.size() >= 3) {
                break;
            }
        }
        return List.copyOf(result);
    }

    /**
     * 从「不要返回/不应命中 X」中提取排除短语，并生成一层温和的中文后缀变体。
     */
    static List<String> negativeTerms(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        Matcher matcher = NEGATIVE_PHRASE.matcher(query);
        while (matcher.find()) {
            String raw = matcher.group(1).strip();
            String cleaned = TRAILING_NOUN.matcher(raw).replaceFirst("");
            if (cleaned.length() >= 2) {
                terms.add(cleaned);
                String withoutModifier = LEADING_MODIFIER.matcher(cleaned).replaceFirst("");
                if (withoutModifier.length() >= 2) {
                    terms.add(withoutModifier);
                }
                if (cleaned.contains("有效")) {
                    terms.add("有效");
                }
            }
            if (raw.length() >= 2) {
                terms.add(raw);
            }
        }
        return List.copyOf(terms);
    }

    /**
     * 对比锚点：用户明确要「废弃/不作为/不支持」的一侧时，
     * 不含这些语义词的候选即使关键词分数高也大概率是干扰项。
     */
    static Set<String> contrastAnchors(String query) {
        if (query == null || query.isBlank()) {
            return Set.of();
        }
        LinkedHashSet<String> anchors = new LinkedHashSet<>();
        for (String word : CONTRAST_ANCHOR_WORDS) {
            if (query.contains(word)) {
                anchors.add(word);
            }
        }
        // 中文近义变体：文档不一定逐字写「不再使用」，常见表述是「不再用」。
        if (query.contains("不再使用")) {
            anchors.add("不再用");
        }
        if (query.contains("二期增强")) {
            anchors.add("二期");
        }
        return Collections.unmodifiableSet(anchors);
    }
}
