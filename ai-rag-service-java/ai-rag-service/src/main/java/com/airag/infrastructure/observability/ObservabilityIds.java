package com.airag.infrastructure.observability;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 把项目现有 traceId 规范成 OpenTelemetry / W3C 要求的 32-hex traceId。
 *
 * <p>设计取舍：项目已有 X-Trace-Id 全链路传播（Java 请求头、Python payload/回调），
 * 不在这一版引入 W3C traceparent 双轨制，而是复用同一个 ID：
 * <ul>
 *   <li>标准 UUID 去横线后正好 32 hex，直接作为 OTel traceId；</li>
 *   <li>非标准 traceId（前端自定义字符串等）用 SHA-256 前 32 hex 做确定性映射，
 *       保证同一 traceId 在 Java / Python 两侧算出同一个 OTel traceId。</li>
 * </ul>
 *
 * <p>这样 log_query.trace_id、log_feedback、Python 日志与 Langfuse trace 天然可互查。
 */
public final class ObservabilityIds {

    private static final Pattern HEX32 = Pattern.compile("^[0-9a-f]{32}$");
    private static final String ZERO_TRACE_ID = "0".repeat(32);

    private ObservabilityIds() {
    }

    /** 规范化为 32-hex OTel traceId；空值时新建一个（UUID 去横线）。 */
    public static String traceId(String raw) {
        if (raw == null || raw.isBlank()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        String cleaned = raw.trim().toLowerCase().replace("-", "");
        if (HEX32.matcher(cleaned).matches() && !ZERO_TRACE_ID.equals(cleaned)) {
            return cleaned;
        }
        return hashPrefix(raw.trim(), 32);
    }

    /** 生成 16-hex OTel spanId。 */
    public static String newSpanId() {
        return hashPrefix(UUID.randomUUID().toString(), 16);
    }

    private static String hashPrefix(String value, int chars) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, chars);
        } catch (Exception e) {
            // SHA-256 是 JDK 必备算法，理论上不可达；降级仍返回合法长度 hex
            StringBuilder sb = new StringBuilder(chars);
            String fallback = UUID.randomUUID().toString().replace("-", "");
            while (sb.length() < chars) {
                sb.append(fallback);
            }
            return sb.substring(0, chars);
        }
    }
}
