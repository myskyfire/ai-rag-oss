package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 分片类型（与 Python chunk_service 中 chunk_type 取值对齐）。
 */
public enum ChunkType {
    TEXT("text", "文本"),
    TABLE("table", "表格"),
    FAQ("faq", "FAQ"),
    TITLE("title", "标题"),
    IMAGE("image", "图片"),
    CODE("code", "代码"),
    SEMANTIC("semantic", "语义"),
    POLICY_CLAUSE("policy_clause", "政策条款");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    ChunkType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static ChunkType fromCode(String code) {
        for (ChunkType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown ChunkType: " + code);
    }
}
