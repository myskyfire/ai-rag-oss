package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 数据来源类型。
 */
public enum SourceType {
    UPLOAD("upload", "本地上传"),
    MANUAL_INPUT("manual_input", "人工录入"),
    FEISHU("feishu", "飞书"),
    CONFLUENCE("confluence", "Confluence"),
    JIRA("jira", "Jira"),
    API_PUSH("api_push", "API 推送"),
    URL_IMPORT("url_import", "URL 导入");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    SourceType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static SourceType fromCode(String code) {
        for (SourceType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown SourceType: " + code);
    }
}
