package com.airag.common.ratelimit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 简易滑动窗口限流器（内存实现）。
 *
 * <p>每个 key 在 timeWindowSeconds 时间内最多允许 maxRequests 次请求。</p>
 */
public class SlidingWindowRateLimiter {

    private final int maxRequests;
    private final long windowMs;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public SlidingWindowRateLimiter(int maxRequests, int timeWindowSeconds) {
        this.maxRequests = maxRequests;
        this.windowMs = timeWindowSeconds * 1000L;
    }

    /**
     * 尝试获取许可，返回 true 表示允许通过。
     *
     * @param key 限流键（如 IP / userId / endpoint）
     */
    public boolean tryAcquire(String key) {
        long now = System.currentTimeMillis();
        Window window = windows.compute(key, (k, w) -> {
            if (w == null || now - w.startMs > windowMs) {
                return new Window(now);
            }
            return w;
        });
        return window.counter.incrementAndGet() <= maxRequests;
    }

    public int getMaxRequests() { return maxRequests; }
    public long getWindowMs() { return windowMs; }

    private static class Window {
        final long startMs;
        final AtomicLong counter = new AtomicLong(0);
        Window(long startMs) { this.startMs = startMs; }
    }
}
