package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 审计结果六态（对标 WeKnora audit_logs.outcome）。
 *
 * <p>写入 {@code kb_audit_log.outcome} 列（varchar）。旧的 {@code success} 布尔字段保留兼容，
 * 由 {@link #isSuccess(String)} 从 outcome 派生：只有 SUCCESS / ACCEPTED 视为成功。</p>
 *
 * <p>本类只表达语义，不主动产生状态：SUCCESS/FAILED 由写操作审计拦截器按 HTTP 状态派生，
 * DENIED 由请求级过滤器在 401/403 时记录；ACCEPTED/PARTIAL/CANCELED 供未来显式标注使用。</p>
 */
public enum AuditOutcome {
    SUCCESS("success", "成功"),
    ACCEPTED("accepted", "已受理"),
    DENIED("denied", "被拒绝"),
    FAILED("failed", "失败"),
    PARTIAL("partial", "部分成功"),
    CANCELED("canceled", "已取消");

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;

    AuditOutcome(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }

    /** success 由 outcome 派生，兼容旧布尔字段。 */
    public boolean isSuccess() {
        return this == SUCCESS || this == ACCEPTED;
    }

    public static boolean isSuccess(String code) {
        AuditOutcome o = fromCodeOrNull(code);
        return o != null && o.isSuccess();
    }

    public static AuditOutcome fromCodeOrNull(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        for (AuditOutcome o : values()) {
            if (o.code.equalsIgnoreCase(code)) {
                return o;
            }
        }
        return null;
    }
}
