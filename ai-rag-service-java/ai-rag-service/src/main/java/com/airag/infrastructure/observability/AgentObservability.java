package com.airag.infrastructure.observability;

import com.airag.common.trace.TraceIdHolder;
import com.airag.common.trace.TraceMetadataHolder;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * LLM / Agent 链路可观测埋点门面（默认 no-op）。
 *
 * <p>设计目标：现在把埋点铺进所有关键路径，将来接入 Langfuse 只需打开开关、填
 * OTLP endpoint 和 key，业务代码零改动。走 OTel 标准 {@code gen_ai.*} 语义约定，
 * Langfuse 的 OTLP endpoint 会把带 gen_ai.* 的 span 渲染成 generation。</p>
 *
 * <p>默认 {@code rag.observability.enabled=false}：所有方法立即返回不可导出的 span，
 * 不序列化、不发网络请求，对现有行为零影响。开启后用 Java 21 内置 HttpClient 直接
 * POST OTLP/HTTP JSON，不引入任何第三方 tracing SDK 依赖。</p>
 *
 * <p>内容脱敏：本类<b>不接收</b> prompt / completion 正文，调用方只传模型、token、耗时、
 * 错误码等元数据；如需上报内容，须调用方显式走 {@code captureContent} 开关。</p>
 */
@Component
public class AgentObservability {

    private static final Logger LOGGER = LoggerFactory.getLogger(AgentObservability.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${rag.observability.enabled:false}")
    private boolean enabled;

    @Value("${rag.observability.otlp-endpoint:}")
    private String otlpEndpoint;

    @Value("${rag.observability.auth-header:}")
    private String authHeader;

    @Value("${rag.observability.project-id:}")
    private String projectId;

    @Value("${rag.observability.service-name:ai-rag-java}")
    private String serviceName;

    @Value("${rag.observability.capture-content:false}")
    private boolean captureContent;

    /** G5 采样率 0..1：有父 span 继承父决策，无父按比例采样；只影响 trace 上报。 */
    @Value("${rag.observability.sample-rate:1.0}")
    private double sampleRate = 1.0D;

    private final java.util.concurrent.ThreadLocalRandom sampler = java.util.concurrent.ThreadLocalRandom.current();

    /** Langfuse Score API：从 OTLP endpoint 派生 base URL；单独 Basic auth 凭据。 */
    @Value("${rag.observability.scores-enabled:false}")
    private boolean scoresEnabled;

    @Value("${rag.observability.scores-url:}")
    private String scoresUrl;

    @Value("${rag.observability.basic-auth:}")
    private String basicAuth;

    /** span 在当前线程内的父子关系；SSE 异步线程无父链时自动降级为 root span。 */
    private final ThreadLocal<Deque<GenAiSpan>> spanStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build();
    private final AtomicInteger dropped = new AtomicInteger();

    /**
     * 开始一个观测 span。开关关闭时返回 enabled=false 的空 span，调用方无需分支。
     *
     * @param name      span 名，建议用 gen_ai.chat / rag.retrieval / rag.tool 等
     * @param kind      OTel span kind：INTERNAL / CLIENT / SERVER
     * @param traceId   可选，跨服务 traceId；为空时取当前 TraceIdHolder
     */
    public GenAiSpan start(String name, String kind, String traceId) {
        if (!enabled) {
            return GenAiSpan.disabled(name);
        }
        String tid = ObservabilityIds.traceId(
            traceId != null && !traceId.isBlank() ? traceId : TraceIdHolder.getOrCreate());
        Deque<GenAiSpan> stack = spanStack.get();
        GenAiSpan parent = stack.peek();
        GenAiSpan span = new GenAiSpan(
            tid,
            ObservabilityIds.newSpanId(),
            parent == null ? null : parent.getSpanId(),
            name,
            kind == null ? "INTERNAL" : kind);
        // G5 ParentBased：有父继承父采样决策，root 按比例采样
        span.setSampled(parent == null ? decideByRate() : parent.isSampled());
        // G8：合并业务 trace 元数据（先写业务 KV，调用方后置的 gen_ai.* 内置 attr 覆盖同名键 → 内置优先）
        attachBusinessMetadata(span);
        stack.push(span);
        return span;
    }

    /** G8：把请求级业务 KV 合并到 span，带 rag.meta. 前缀避免与内置语义字段混淆。 */
    private void attachBusinessMetadata(GenAiSpan span) {
        if (TraceMetadataHolder.isEmpty()) {
            return;
        }
        try {
            TraceMetadataHolder.snapshot().forEach((k, v) -> span.attr("rag.meta." + k, v));
        } catch (RuntimeException e) {
            LOGGER.debug("observability metadata attach failed | reason={}", e.getMessage());
        }
    }

    /** G5 采样决策：sampleRate<=0 全丢弃，>=1 全采，否则按比例。 */
    private boolean decideByRate() {
        if (sampleRate >= 1.0D) {
            return true;
        }
        if (sampleRate <= 0.0D) {
            return false;
        }
        return sampler.nextDouble() < sampleRate;
    }

    /** 当前活跃 span（供工具方法在异步线程里显式挂靠）。 */
    public GenAiSpan current() {
        return spanStack.get().peek();
    }

    /**
     * 以显式父 span 开始一个 span（G2 异步 trace 续接）。
     *
     * <p>用于工具方法在 SSE 异步线程 / 跨线程回调里挂靠请求根 span：这些线程没有继承
     * {@code spanStack} 的 ThreadLocal，普通 {@link #start(String, String, String)} 会降级为
     * 并列 root。调用方把根 span 的 traceId/spanId 经 toolContext 传入，即可重建父子链。</p>
     *
     * <p>本方法不会把新 span 压入当前线程栈（避免污染异步线程的栈），由调用方在结束时
     * 显式 {@link #finish(GenAiSpan)} / {@link #fail(GenAiSpan, String)}。</p>
     *
     * @param name          span 名
     * @param kind          OTel span kind
     * @param traceId       显式 traceId（项目单一口径 X-Trace-Id 映射值）；空则取 ThreadLocal
     * @param parentSpanId  显式父 spanId；空则降级为 root（等价于普通 start）
     */
    public GenAiSpan startWithParent(String name, String kind, String traceId, String parentSpanId) {
        if (!enabled) {
            return GenAiSpan.disabled(name);
        }
        String tid = ObservabilityIds.traceId(
            traceId != null && !traceId.isBlank() ? traceId : TraceIdHolder.getOrCreate());
        GenAiSpan span = new GenAiSpan(
            tid,
            ObservabilityIds.newSpanId(),
            parentSpanId == null || parentSpanId.isBlank() ? null : parentSpanId,
            name,
            kind == null ? "INTERNAL" : kind);
        // 显式挂靠的异步工具 span 无本地父对象可读，按全局比例采样（默认 1.0 全采）
        span.setSampled(decideByRate());
        attachBusinessMetadata(span);
        return span;
    }

    /** 结束并导出 span；失败只记日志，绝不影响业务主流程。 */
    public void finish(GenAiSpan span) {
        if (span == null || !span.isEnabled()) {
            return;
        }
        try {
            Deque<GenAiSpan> stack = spanStack.get();
            stack.remove(span);
            if (stack.isEmpty()) {
                spanStack.remove();
            }
            span.finishOkIfNeeded();
            span.setSequence(dropped.incrementAndGet());
            // G5：未命中采样的 span 仍完成出栈（父子链一致），只是不导出
            if (!span.isSampled()) {
                return;
            }
            if (otlpEndpoint == null || otlpEndpoint.isBlank()) {
                return;
            }
            exportOne(span);
        } catch (Exception e) {
            LOGGER.debug("observability finish failed | span={} | reason={}", span.getName(), e.getMessage());
        }
    }

    /** 结束并标记错误；errorCode 只存短码，不存堆栈或正文。 */
    public void fail(GenAiSpan span, String errorCode) {
        if (span == null || !span.isEnabled()) {
            return;
        }
        span.finishError(errorCode);
        finish(span);
    }

    /** 内容上报开关；默认关闭，调用方在写 prompt/completion 属性前必须检查。 */
    public boolean captureContent() {
        return enabled && captureContent;
    }

    private void exportOne(GenAiSpan span) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("resourceSpans", List.of(resourceSpans(span)));
        try {
            String body = MAPPER.writeValueAsString(root);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(otlpEndpoint))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json");
            if (authHeader != null && !authHeader.isBlank()) {
                builder.header("Authorization", authHeader);
            }
            if (projectId != null && !projectId.isBlank()) {
                builder.header("langfuse-project-id", projectId);
                builder.header("x-langfuse-ingestion-version", "4");
            }
            httpClient.sendAsync(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.discarding())
                .exceptionally(ex -> {
                    LOGGER.debug("observability export failed | span={} | reason={}",
                        span.getName(), ex.getMessage());
                    return null;
                });
        } catch (Exception e) {
            LOGGER.debug("observability export build failed | span={}", span.getName(), e);
        }
    }

    private Map<String, Object> resourceSpans(GenAiSpan span) {
        Map<String, Object> resource = Map.of(
            "attributes", List.of(stringAttr("service.name", serviceName)));
        Map<String, Object> scope = Map.of("name", "ai-rag-observability", "version", "1.0");
        Map<String, Object> scopeSpan = new LinkedHashMap<>();
        scopeSpan.put("traceId", span.getTraceId());
        scopeSpan.put("spanId", span.getSpanId());
        if (span.getParentSpanId() != null) {
            scopeSpan.put("parentSpanId", span.getParentSpanId());
        }
        scopeSpan.put("name", span.getName());
        scopeSpan.put("kind", span.getKind());
        scopeSpan.put("startTimeUnixNano", String.valueOf(span.getStartNanos()));
        scopeSpan.put("endTimeUnixNano", String.valueOf(span.getEndNanos() > 0
            ? span.getEndNanos() : System.nanoTime()));
        List<Map<String, Object>> attrs = new ArrayList<>();
        span.getAttributes().forEach((k, v) -> attrs.add(toAttr(k, v)));
        scopeSpan.put("attributes", attrs);
        if ("ERROR".equals(span.getStatusCode())) {
            scopeSpan.put("status", Map.of(
                "code", "STATUS_CODE_ERROR",
                "message", span.getStatusMessage() == null ? "error" : span.getStatusMessage()));
        }
        return Map.of("resource", resource, "scopeSpans", List.of(
            Map.of("scope", scope, "spans", List.of(scopeSpan))));
    }

    private static Map<String, Object> stringAttr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private static Map<String, Object> toAttr(String key, Object value) {
        if (value == null) {
            return stringAttr(key, "");
        }
        if (value instanceof Number n) {
            return Map.of("key", key, "value", Map.of("intValue", String.valueOf(n.longValue())));
        }
        if (value instanceof Boolean b) {
            return Map.of("key", key, "value", Map.of("boolValue", b));
        }
        return stringAttr(key, String.valueOf(value));
    }

    /**
     * 上报用户反馈 score 到 Langfuse（默认关闭，失败不影响反馈入库）。
     *
     * <p>traceId 用项目现有 X-Trace-Id 经确定性映射得到，与 span 的 traceId 一致；
     * 反馈的点赞/点踩映射成 BOOLEAN score（1/0），category 放 comment。
     * 用 Langfuse REST API：POST {baseUrl}/api/public/scores，HTTP Basic Auth。</p>
     *
     * @param rawTraceId 查询日志里的 traceId（UUID 或自定义串）
     * @param scoreName  score 名称，如 user_feedback
     * @param value      BOOLEAN 用 1/0，NUMERIC 用浮点数
     * @param comment    备注（反馈分类等），可为 null
     */
    public void publishScore(String rawTraceId, String scoreName, double value, String comment) {
        if (!enabled || !scoresEnabled || scoresUrl == null || scoresUrl.isBlank()) {
            return;
        }
        try {
            String tid = ObservabilityIds.traceId(rawTraceId);
            Map<String, Object> score = new LinkedHashMap<>();
            score.put("id", "feedback-" + tid + "-" + scoreName);
            score.put("traceId", tid);
            score.put("name", scoreName == null ? "user_feedback" : scoreName);
            score.put("value", value);
            score.put("dataType", "BOOLEAN");
            if (comment != null && !comment.isBlank()) {
                score.put("comment", comment.length() > 500 ? comment.substring(0, 500) : comment);
            }
            String body = MAPPER.writeValueAsString(List.of(score));
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(scoresUrl))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json");
            if (basicAuth != null && !basicAuth.isBlank()) {
                builder.header("Authorization", basicAuth);
            }
            httpClient.sendAsync(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.discarding())
                .exceptionally(ex -> {
                    LOGGER.debug("observability score export failed | trace={} | reason={}",
                        tid, ex.getMessage());
                    return null;
                });
        } catch (Exception e) {
            LOGGER.debug("observability score build failed | reason={}", e.getMessage());
        }
    }

    /** 仅用于测试/诊断：当前是否启用。 */
    public boolean isEnabled() { return enabled; }
}
