package com.airag.domain.quota;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额检查结果。
 *
 * <p>方案验收标准 1 要求「超限上传返回明确错误码 + 当前用量/上限（不是泛化 500）」，
 * 故结果里带 {@link #getViolations()} 快照，由调用方原样塞进错误响应。</p>
 *
 * <p>{@code allowed} 与 {@code violations} 的关系：软限命中时两者同时为真、
 * 非空——即「放行但带告警」。调用方据此可以把 warning 回传给前端。</p>
 */
public class QuotaCheckResult {

    private final boolean allowed;
    private final Map<String, Object> violations;

    private QuotaCheckResult(boolean allowed, Map<String, Object> violations) {
        this.allowed = allowed;
        this.violations = violations == null ? Collections.<String, Object>emptyMap() : violations;
    }

    /** 放行，且没有任何维度命中。 */
    public static QuotaCheckResult allow() {
        return new QuotaCheckResult(true, Collections.<String, Object>emptyMap());
    }

    /**
     * 构造结果。
     *
     * @param allowed    是否放行
     * @param violations 命中维度快照（即便放行也保留，供软限告警回传）
     */
    public static QuotaCheckResult of(boolean allowed, Map<String, Object> violations) {
        return new QuotaCheckResult(allowed, violations);
    }

    public boolean isAllowed() {
        return allowed;
    }

    public Map<String, Object> getViolations() {
        return violations;
    }

    public boolean hasViolations() {
        return !violations.isEmpty();
    }

    /**
     * 拼一句人类可读的提示，用于错误 message。
     *
     * <p>形如：{@code 文档数已达上限（当前 10000 / 上限 10000）}。</p>
     */
    public String describe() {
        if (violations.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> entry : violations.entrySet()) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            if (entry.getValue() instanceof Map) {
                Map<?, ?> detail = (Map<?, ?>) entry.getValue();
                sb.append(detail.get("label"))
                  .append("已达上限（当前 ").append(detail.get("current"))
                  .append(" / 上限 ").append(detail.get("limit")).append("）");
            } else {
                sb.append(entry.getKey()).append(" 超限");
            }
        }
        return sb.toString();
    }

    /**
     * 导出为响应体结构。
     */
    public Map<String, Object> toPayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("allowed", allowed);
        payload.put("violations", violations);
        return payload;
    }
}
