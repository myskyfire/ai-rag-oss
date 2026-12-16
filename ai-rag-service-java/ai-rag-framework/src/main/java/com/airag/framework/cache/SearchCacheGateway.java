package com.airag.framework.cache;

import tools.jackson.databind.ObjectMapper;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 检索结果缓存网关。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1。</p>
 *
 * <p>三条硬约束（改动时不要推翻）：</p>
 * <ol>
 *   <li><b>fail-open</b>：任何 Redis 异常都直接返回"未命中/写失败"，绝不向上抛，
 *       缓存故障不能影响检索可用性。</li>
 *   <li><b>JSON 序列化</b>：不用 Java 原生序列化。类字段变更后 Java 序列化会反序列化失败，
 *       而 JSON 可以按字段名宽松反序列化，且缓存内容可读可排查。</li>
 *   <li><b>版本化键前缀</b>：键里带 {@code v1}，序列化格式变化时整体切版本，不做兼容。</li>
 * </ol>
 *
 * <p>本类只负责"存取"，不做"该不该缓存"的业务判断——那是调用方的事。</p>
 */
@Component
public class SearchCacheGateway {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchCacheGateway.class);

    /** 键前缀，含序列化格式版本号。 */
    public static final String KEY_PREFIX = "rag:search:v1:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public SearchCacheGateway(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * 读取缓存并反序列化为指定类型。
     *
     * @param key   完整缓存键
     * @param clazz 目标类型
     * @param <T>   目标类型
     * @return 反序列化后的对象；未命中、Redis 异常或反序列化失败均返回 {@code null}
     */
    public <T> T get(String key, Class<T> clazz) {
        try {
            String payload = redisTemplate.opsForValue().get(key);
            if (payload == null || payload.isEmpty()) {
                return null;
            }
            return objectMapper.readValue(payload, clazz);
        } catch (Exception e) {
            // 反序列化失败等价于未命中：可能是旧版本 payload，直接跳过缓存。
            LOGGER.warn("【检索缓存】读取失败，按未命中处理 | key={} | error={}", key, e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 写入缓存。写失败只记日志，不影响调用方。
     *
     * @param key        完整缓存键
     * @param value      待缓存对象
     * @param ttlSeconds 过期秒数；小于等于 0 时不写入
     */
    public void put(String key, Object value, long ttlSeconds) {
        if (ttlSeconds <= 0 || value == null) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(key, payload, ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOGGER.warn("【检索缓存】写入失败，跳过回填 | key={} | error={}", key, e.getClass().getSimpleName());
        }
    }

    /**
     * 删除单个缓存键。仅在需要定向失效时使用；权限维度请走 aclVersion 递增，不要用本方法。
     */
    public void evict(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            LOGGER.warn("【检索缓存】删除失败 | key={} | error={}", key, e.getClass().getSimpleName());
        }
    }

    /**
     * 探测 Redis 是否可用，用于启动自检与运维排查。
     *
     * @return {@code true} 表示可用
     */
    public boolean isAvailable() {
        try {
            redisTemplate.hasKey(KEY_PREFIX + "health-probe");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 仅供测试与排查：批量统计现存键数量（不做业务用途）。 */
    public long approximateKeyCount(Collection<String> sampleKeys) {
        if (sampleKeys == null || sampleKeys.isEmpty()) {
            return 0L;
        }
        try {
            Long count = redisTemplate.countExistingKeys(sampleKeys);
            return count == null ? 0L : count;
        } catch (Exception e) {
            return 0L;
        }
    }
}
