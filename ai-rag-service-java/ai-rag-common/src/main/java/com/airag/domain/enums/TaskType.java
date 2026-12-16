package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 任务类型。
 */
public enum TaskType {
    PARSE("parse", "解析"),
    CHUNK("chunk", "分块"),
    REEMBED("embed", "重新向量化"),
    INDEX("index", "索引写入"),
    SYNC("sync", "同步"),
    DELETE_INDEX("delete_index", "删除索引"),
    REINDEX("reindex", "重建索引"),
    CLEANUP("cleanup", "清理"),
    ROLLBACK("rollback", "版本回滚"),
    PREVIEW("preview", "预览"),
    SUMMARY("summary", "摘要"),
    CHUNK_QUESTION("chunk_question", "问题生成");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    TaskType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static TaskType fromCode(String code) {
        for (TaskType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown TaskType: " + code);
    }
}
