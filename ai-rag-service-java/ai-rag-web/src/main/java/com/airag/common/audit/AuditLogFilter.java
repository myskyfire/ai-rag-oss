package com.airag.common.audit;

import com.airag.common.trace.TraceIdHolder;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 审计日志过滤器 —— 记录每个 REST API 请求的关键信息。
 *
 * <p>记录：方法、路径、来源IP、traceId、耗时、状态码。日志自动脱敏（过滤敏感参数）。</p>
 */
@Component
@Order(2)
public class AuditLogFilter implements Filter {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    private static final String[] SENSITIVE_PARAMS = {
        "password", "secret", "token", "apiKey", "accessKey", "credential"
    };

    private final AuditDeniedRecorder deniedRecorder;

    public AuditLogFilter(AuditDeniedRecorder deniedRecorder) {
        this.deniedRecorder = deniedRecorder;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        long startMs = System.currentTimeMillis();
        String traceId = TraceIdHolder.getOrCreate();
        String method = httpRequest.getMethod();
        String uri = httpRequest.getRequestURI();
        String query = desensitizeQuery(httpRequest.getQueryString());
        String clientIp = getClientIp(httpRequest);

        try {
            chain.doFilter(request, response);
        } finally {
            HttpServletResponse httpResponse = (HttpServletResponse) response;
            int status = httpResponse.getStatus();
            long latencyMs = System.currentTimeMillis() - startMs;
            AUDIT.info("method={} uri={} query={} status={} latencyMs={} ip={} traceId={}",
                    method, uri, query, status, latencyMs, clientIp, traceId);
            // G1：鉴权拒绝（401/403）落 denied 审计，覆盖 Filter/拦截器层失败（开关关闭时为空操作）
            if (deniedRecorder != null) {
                deniedRecorder.recordIfDenied(httpRequest, status, latencyMs);
            }
        }
    }

    /**
     * 脱敏查询参数中的敏感字段。
     */
    private String desensitizeQuery(String queryString) {
        if (queryString == null || queryString.isBlank()) return "";
        for (String param : SENSITIVE_PARAMS) {
            queryString = queryString.replaceAll("(?i)(" + param + "=[^&]*)", param + "=***");
        }
        return queryString;
    }

    private String getClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            return xForwardedFor.split(",")[0].trim();
        }
        String xRealIp = request.getHeader("X-Real-IP");
        if (xRealIp != null && !xRealIp.isBlank()) {
            return xRealIp;
        }
        return request.getRemoteAddr();
    }
}
