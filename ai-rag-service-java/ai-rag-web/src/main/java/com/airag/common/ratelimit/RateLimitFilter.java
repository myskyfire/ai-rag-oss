package com.airag.common.ratelimit;

import com.airag.common.response.ApiResponse;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 限流过滤器 —— 基于 IP 的分布式限流。
 *
 * <p>优先使用 Redis 原子限流（{@link RedisRateLimiter}），Redis 不可用时回退
 * 进程内 {@link SlidingWindowRateLimiter}（fail-open）。默认 60 秒内每 IP 最多
 * 300 次请求，按 /rag 前缀拦截；429 响应附带 {@code Retry-After} 与
 * {@code X-RateLimit-*} 头。</p>
 */
@Component
@Order(1)
public class RateLimitFilter implements Filter {

    private static final Logger LOGGER = LoggerFactory.getLogger(RateLimitFilter.class);

    @Value("${rag.rate-limit.max-requests:300}")
    private int maxRequests;

    @Value("${rag.rate-limit.window-seconds:60}")
    private int windowSeconds;

    private static final String RATE_LIMITED_MSG = "Too many requests, please try later";

    private final RedisRateLimiter redisRateLimiter;
    private volatile SlidingWindowRateLimiter fallbackLimiter;

    public RateLimitFilter(RedisRateLimiter redisRateLimiter) {
        this.redisRateLimiter = redisRateLimiter;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        String path = httpRequest.getRequestURI();

        // 仅对 /rag 路径限流
        if (path != null && path.startsWith("/rag")) {
            String clientIp = getClientIp(httpRequest);
            if (!tryAcquire(clientIp)) {
                LOGGER.warn("Rate limit hit for IP {} on path {}", clientIp, path);
                writeRateLimited((HttpServletResponse) response);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private boolean tryAcquire(String clientIp) {
        Long used = redisRateLimiter.incrementAndGet(clientIp, maxRequests, windowSeconds);
        if (used != null) {
            return used <= maxRequests;
        }
        // Redis 不可用：回退进程内限流，不阻断请求
        return getFallbackLimiter().tryAcquire(clientIp);
    }

    private void writeRateLimited(HttpServletResponse response) throws IOException {
        response.setStatus(429);
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Retry-After", String.valueOf(windowSeconds));
        response.setHeader("X-RateLimit-Limit", String.valueOf(maxRequests));
        response.setHeader("X-RateLimit-Remaining", "0");
        response.getWriter().write(
            "{\"code\":429,\"message\":\"" + RATE_LIMITED_MSG + "\",\"traceId\":\""
                + TraceIdHolder.getOrCreate() + "\"}");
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

    private SlidingWindowRateLimiter getFallbackLimiter() {
        if (fallbackLimiter == null) {
            synchronized (this) {
                if (fallbackLimiter == null) {
                    fallbackLimiter = new SlidingWindowRateLimiter(maxRequests, windowSeconds);
                    LOGGER.info("Fallback in-memory rate limiter initialized | maxRequests={} | windowSeconds={}",
                        maxRequests, windowSeconds);
                }
            }
        }
        return fallbackLimiter;
    }
}
