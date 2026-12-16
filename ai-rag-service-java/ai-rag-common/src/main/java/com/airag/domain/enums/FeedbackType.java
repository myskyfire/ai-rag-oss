package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 用户反馈类型。
 */
public enum FeedbackType {
    LIKE("like", "有用"),
    DISLIKE("dislike", "没用"),
    REPORT("report", "举报");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    FeedbackType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static FeedbackType fromCode(String code) {
        for (FeedbackType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown FeedbackType: " + code);
    }
}
