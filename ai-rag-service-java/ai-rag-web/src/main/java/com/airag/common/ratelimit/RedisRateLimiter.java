package com.airag.common.ratelimit;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 基于 Redis 的分布式原子限流器（固定窗口计数）。
 *
 * <p>通过 Lua 脚本原子执行 {@code INCR + EXPIRE}，保证多实例部署下限流计数一致；
 * 取代进程内 {@link SlidingWindowRateLimiter} 的单实例局限。</p>
 *
 * <p>限流是读接口保护，Redis 故障时上层回退到进程内限流（fail-open），
 * 不以限流器故障阻断正常请求。</p>
 */
@Component
public class RedisRateLimiter {

    private static final Logger LOGGER = LoggerFactory.getLogger(RedisRateLimiter.class);

    private static final String KEY_PREFIX = "rag:rate-limit:";

    /**
     * 原子脚本：首次写入时设置过期窗口，返回当前窗口内累计请求数。
     * KEYS[1]=限流键，ARGV[1]=窗口秒数。
     */
    private static final DefaultRedisScript<Long> INCR_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('INCR', KEYS[1]) "
                    + "if current == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
                    + "return current",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 尝试获取许可。
     *
     * @param key           限流键（IP / 用户 / API key + route group）
     * @param maxRequests   窗口内允许的最大请求数
     * @param windowSeconds 窗口秒数
     * @return 当前窗口内累计请求数（用于生成剩余配额头）；返回 null 表示 Redis 不可用
     */
    public Long incrementAndGet(String key, int maxRequests, int windowSeconds) {
        try {
            Long count = redisTemplate.execute(
                    INCR_SCRIPT, List.of(KEY_PREFIX + key), String.valueOf(windowSeconds));
            if (count != null) {
                return count;
            }
            LOGGER.warn("Redis 限流脚本返回空，视为不可用 | key={}", key);
            return null;
        } catch (Exception e) {
            LOGGER.warn("Redis 限流失败，回退进程内限流 | key={} | error={}", key, e.getClass().getSimpleName());
            return null;
        }
    }
}
