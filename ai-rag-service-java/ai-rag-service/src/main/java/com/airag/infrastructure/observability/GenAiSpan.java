package com.airag.infrastructure.observability;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一个待导出的 OTel span（内存态）。
 *
 * <p>只保留 Langfuse / OTel 映射需要的字段：
 * traceId/spanId/parentSpanId、起止时间、gen_ai.* 元数据属性和状态。
 * 默认不保存 prompt / completion 正文（内容脱敏策略）。</p>
 */
public final class GenAiSpan {

    private final String traceId;
    private final String spanId;
    private final String parentSpanId;
    private final String name;
    private final String kind;
    private final long startNanos;
    private final Map<String, Object> attributes = new LinkedHashMap<>();

    private long endNanos;
    private String statusCode = "UNSET";
    private String statusMessage;
    private int sequence;
    private final boolean enabled;
    /** G5 采样决策：false 表示本 span 不导出（父子链仍完整、spanId 仍分配）。 */
    private boolean sampled = true;

    /** 开关关闭时的空 span：所有操作是 no-op，调用方无需写 if(enabled) 分支。 */
    public static GenAiSpan disabled(String name) {
        return new GenAiSpan("", "", null, name, "INTERNAL", false);
    }

    public GenAiSpan(String traceId, String spanId, String parentSpanId, String name, String kind) {
        this(traceId, spanId, parentSpanId, name, kind, true);
    }

    private GenAiSpan(String traceId, String spanId, String parentSpanId, String name, String kind,
                      boolean enabled) {
        this.traceId = traceId;
        this.spanId = spanId;
        this.parentSpanId = parentSpanId;
        this.name = name;
        this.kind = kind;
        this.enabled = enabled;
        this.startNanos = System.nanoTime();
    }

    public GenAiSpan attr(String key, Object value) {
        if (key != null && value != null) {
            attributes.put(key, value);
        }
        return this;
    }

    public void finishOk() {
        if (!enabled) return;
        this.endNanos = System.nanoTime();
        this.statusCode = "OK";
    }

    public void finishOkIfNeeded() {
        if (enabled && endNanos == 0) finishOk();
    }

    public void finishError(String message) {
        if (!enabled) return;
        this.endNanos = System.nanoTime();
        this.statusCode = "ERROR";
        String safe = message == null ? "error" : message;
        this.statusMessage = safe.length() > 512 ? safe.substring(0, 512) : safe;
    }

    public boolean isEnabled() { return enabled; }
    public boolean isEnded() { return endNanos > 0; }
    public void setSequence(int sequence) { this.sequence = sequence; }
    public boolean isSampled() { return sampled; }
    public void setSampled(boolean sampled) { this.sampled = sampled; }

    public String getTraceId() { return traceId; }
    public String getSpanId() { return spanId; }
    public String getParentSpanId() { return parentSpanId; }
    public String getName() { return name; }
    public String getKind() { return kind; }
    public long getStartNanos() { return startNanos; }
    public long getEndNanos() { return endNanos; }
    public String getStatusCode() { return statusCode; }
    public String getStatusMessage() { return statusMessage; }
    public Map<String, Object> getAttributes() { return attributes; }
    public int getSequence() { return sequence; }
}
