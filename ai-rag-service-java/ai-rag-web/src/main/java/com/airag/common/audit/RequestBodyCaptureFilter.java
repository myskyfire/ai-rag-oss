package com.airag.common.audit;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.util.ContentCachingRequestWrapper;

/**
 * G9 请求体脱敏采集（对标 WeKnora middleware/logger.go，默认关闭）。
 *
 * <p>开启后用 {@link ContentCachingRequestWrapper} 透传请求（下游仍可读 body），
 * 待业务处理完成后从缓存中取 ≤10KB body，正则脱敏凭据字段后打到独立 logger
 * {@code BODY_CAPTURE}。<b>只记日志，绝不落审计表或数据库</b>，符合低敏约束。</p>
 *
 * <p>跳过场景：SSE（{@code text/event-stream} 或 stream 路径）、multipart 文件上传、
 * GET/DELETE 等无 body 方法。任何异常静默降级，不影响主链路。</p>
 */
@Component
@Order(1)
public class RequestBodyCaptureFilter implements Filter {

    private static final Logger CAPTURE = LoggerFactory.getLogger("BODY_CAPTURE");

    /** KEYS 必须整体用非捕获组包裹，否则交替符 | 会破坏外层捕获组的括号配对。 */
    private static final String KEYS = "(?:password|passwd|secret|token|api[_-]?key|access[_-]?key|credential|authorization)";
    /** JSON 形式 "key":"value"：group1=前缀（含 key 与冒号），group2=值。 */
    private static final Pattern SENSITIVE_JSON = Pattern.compile(
        "(?i)(\"" + KEYS + "\"\\s*:\\s*)\"([^\"]*)\"");
    /** 表单形式 key=value：group1=前缀（含 key 与 =），group2=值。 */
    private static final Pattern SENSITIVE_FORM = Pattern.compile(
        "(?i)(" + KEYS + "=)([^&,\\s]+)");
    private static final int MAX_BODY_BYTES = 10 * 1024;

    @Value("${rag.audit.body-capture-enabled:false}")
    private boolean enabled;

    public void setEnabledForTest(boolean enabled) {
        this.enabled = enabled;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!enabled || !(request instanceof HttpServletRequest http)) {
            chain.doFilter(request, response);
            return;
        }
        if (!shouldCapture(http)) {
            chain.doFilter(request, response);
            return;
        }
        ContentCachingRequestWrapper wrapper = new ContentCachingRequestWrapper(http, MAX_BODY_BYTES);
        try {
            chain.doFilter(wrapper, response);
        } finally {
            try {
                captureBody(wrapper);
            } catch (Exception e) {
                // 采集失败静默降级，绝不影响业务响应
            }
        }
    }

    private boolean shouldCapture(HttpServletRequest request) {
        String method = request.getMethod();
        if (!"POST".equals(method) && !"PUT".equals(method) && !"PATCH".equals(method)) {
            return false;
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase().contains("multipart/")) {
            return false;
        }
        String accept = request.getHeader("Accept");
        if (accept != null && accept.toLowerCase().contains("text/event-stream")) {
            return false;
        }
        String path = request.getRequestURI();
        return path == null || !path.contains("/stream");
    }

    private void captureBody(ContentCachingRequestWrapper wrapper) {
        byte[] cached = wrapper.getContentAsByteArray();
        if (cached.length == 0) {
            return;
        }
        int len = Math.min(cached.length, MAX_BODY_BYTES);
        String body = new String(cached, 0, len, StandardCharsets.UTF_8);
        String safe = redact(body);
        CAPTURE.info("uri={} method={} bodyBytes={} traceId={} body={}",
                wrapper.getRequestURI(), wrapper.getMethod(), cached.length,
                com.airag.common.trace.TraceIdHolder.getOrCreate(), safe);
    }

    /** 正则脱敏：把敏感字段的 value 替换为 ***，保留字段名便于定位；工具方法便于单测。 */
    static String redact(String body) {
        if (body == null || body.isEmpty()) {
            return body;
        }
        String jsonSafe = SENSITIVE_JSON.matcher(body)
                .replaceAll(m -> m.group(1) + "\"***\"");
        return SENSITIVE_FORM.matcher(jsonSafe)
                .replaceAll(m -> m.group(1) + "***");
    }
}
