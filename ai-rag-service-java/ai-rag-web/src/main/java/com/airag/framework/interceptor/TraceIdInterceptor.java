package com.airag.framework.interceptor;

import com.airag.common.trace.TraceIdHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.UUID;

/**
 * 全链路 traceId 拦截器。
 *
 * <p>从 HTTP Header {@code X-Trace-Id} 中读取 traceId，设置到 {@link TraceIdHolder} 和 SLF4J MDC。
 * 外部调用方应主动传入，以便端到端串联；浏览器发起的请求未传时自动生成 UUID。</p>
 *
 * <p>设计依据：跨系统身份传递与权限隔离设计方案 — 全链路跟踪要求</p>
 *
 * @since 2026-07-11
 */
public class TraceIdInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(TraceIdInterceptor.class);
    private static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final String MDC_KEY = "traceId";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
            LOGGER.debug("【traceId自动生成】请求未携带 X-Trace-Id | path={} | generated={}",
                    request.getRequestURI(), traceId);
        }
        TraceIdHolder.set(traceId.trim());
        MDC.put(MDC_KEY, traceId.trim());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) throws Exception {
        MDC.remove(MDC_KEY);
        TraceIdHolder.clear();
    }
}
