package com.airag.domain.search.service;

import java.util.regex.Pattern;

/**
 * 代码检索的查询形态识别（阶段 3）。
 *
 * <p>三类形态对应不同召回通道：</p>
 * <ul>
 *   <li>{@code SYMBOL}：函数名/类名/下划线标识符/文件路径/代码片段 → BM25 稀疏检索；</li>
 *   <li>{@code NATURAL}：自然语言描述 → 稠密向量检索；</li>
 *   <li>{@code MIXED}：标识符 + 自然语言 → hybrid 融合后重排。</li>
 * </ul>
 *
 * <p>纯函数、零 LLM、零外部依赖；仅在 {@code rag.search.code-routing.enabled=true}
 * 且调用方未显式指定 searchMode 时生效。</p>
 */
public final class CodeQueryRouter {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{2,}");
    private static final Pattern CAMEL_CASE = Pattern.compile("[a-z][A-Z]");
    private static final Pattern FILE_PATH = Pattern.compile("[A-Za-z0-9_-]+\\.(java|py|js|ts|go|rs|cpp|sql|yaml|yml|json|xml)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE_MARK = Pattern.compile("[`{}()\\[\\];]|->|=>|::");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    private CodeQueryRouter() {}

    public enum Shape { SYMBOL, NATURAL, MIXED }

    public static Shape detect(String query) {
        if (query == null || query.isBlank()) {
            return Shape.NATURAL;
        }
        boolean identifier = IDENTIFIER.matcher(query).find()
                || CAMEL_CASE.matcher(query).find()
                || FILE_PATH.matcher(query).find()
                || CODE_MARK.matcher(query).find();
        int cjkCount = 0;
        for (int i = 0; i < query.length(); i++) {
            if (CJK.matcher(String.valueOf(query.charAt(i))).matches()) {
                cjkCount++;
            }
        }
        boolean natural = cjkCount >= 4 || query.contains("?") || query.contains("？")
                || query.contains("怎么") || query.contains("如何") || query.contains("什么");
        if (identifier && natural) {
            return Shape.MIXED;
        }
        return identifier ? Shape.SYMBOL : Shape.NATURAL;
    }

    /** 符号查询送 BM25 前把点号/括号等标点转成空格，避免整串无法命中分词。 */
    public static String normalizeForKeyword(String query) {
        if (query == null) {
            return null;
        }
        return query.replaceAll("[^A-Za-z0-9_\\u4e00-\\u9fff]+", " ").trim().replaceAll("\\s+", " ");
    }

    /** 把形态映射为检索通道；显式 searchMode 不在此处处理。 */
    public static String resolveSearchMode(String query) {
        Shape shape = detect(query);
        return switch (shape) {
            case SYMBOL -> "keyword";
            case NATURAL -> "vector";
            case MIXED -> "hybrid";
        };
    }
}
