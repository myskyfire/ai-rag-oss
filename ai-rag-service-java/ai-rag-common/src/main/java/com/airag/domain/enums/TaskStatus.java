package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 任务状态。
 */
public enum TaskStatus {
    PENDING("pending", "等待中"),
    PROCESSING("processing", "执行中"),
    SUCCESS("success", "成功"),
    FAILED("failed", "失败"),
    CANCELLED("cancelled", "已取消"),
    /** 已忽略：管理员确认过的失败任务，不再自动重试、不计入失败告警 */
    IGNORED("ignored", "已忽略");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    TaskStatus(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static TaskStatus fromCode(String code) {
        for (TaskStatus t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown TaskStatus: " + code);
    }
}
