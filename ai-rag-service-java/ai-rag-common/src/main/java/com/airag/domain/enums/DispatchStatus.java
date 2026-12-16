package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Outbox 事件分发状态（与 kb_index_outbox_event.dispatch_status 字段对齐）。
 */
public enum DispatchStatus {
    PENDING("pending", "待分发"),
    DISPATCHED("dispatched", "已分发"),
    COMPLETED("completed", "已完成"),
    FAILED("failed", "失败");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    DispatchStatus(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    public static DispatchStatus fromCode(String code) {
        for (DispatchStatus t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        throw new IllegalArgumentException("Unknown DispatchStatus: " + code);
    }
}
