package com.airag.common.trace;

import java.io.IOException;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 全局 trace_id 拦截器（最高优先级）。
 * 1. 从前端 Request Header 读取 X-Trace-Id（若有），否则自动生成
 * 2. 写入 TraceIdHolder 供全链路使用
 * 3. 响应头回传 X-Trace-Id 给前端
 * 4. 请求结束后清理 ThreadLocal
 */
@Component
@Order(Integer.MIN_VALUE)
public class TraceIdFilter implements Filter {

    private static final String HEADER_TRACE_ID = "X-Trace-Id";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        // 从前端 header 取或自动生成
        String traceId = httpRequest.getHeader(HEADER_TRACE_ID);
        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = java.util.UUID.randomUUID().toString();
        }
        TraceIdHolder.set(traceId);

        // 回传响应头
        httpResponse.setHeader(HEADER_TRACE_ID, traceId);

        try {
            chain.doFilter(request, response);
        } finally {
            TraceIdHolder.clear();
        }
    }
}
