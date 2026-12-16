package com.airag.domain.enums;

/**
 * 反馈标准化分类。
 */
public enum FeedbackCategory {
    HELPFUL("helpful", "有帮助"),
    INCORRECT("incorrect", "回答错误"),
    IRRELEVANT("irrelevant", "不相关"),
    MISSING("missing", "信息缺失"),
    UNSAFE("unsafe", "不安全内容"),
    STALE("stale", "内容过时"),
    SOURCE_ISSUE("source_issue", "来源问题");

    private final String code;
    private final String label;

    FeedbackCategory(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static FeedbackCategory fromCode(String code) {
        if (code == null || code.isBlank()) {
            return HELPFUL;
        }
        for (FeedbackCategory c : values()) {
            if (c.code.equalsIgnoreCase(code)) return c;
        }
        return HELPFUL;
    }
}
