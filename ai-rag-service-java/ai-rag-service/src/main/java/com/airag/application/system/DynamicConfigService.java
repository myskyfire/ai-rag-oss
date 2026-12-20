package com.airag.application.system;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 配置热更新（P2-10）：轻量、零新外部依赖的配置中心骨架。
 *
 * <p>为什么不引 nacos / Spring Cloud Bus：那是部署形态级改动（要注册中心 + 消息总线），
 * 与本项目的单体内多模块、Redis 已可用的现状不匹配。本实现用 Redis Hash 存动态配置、
 * pub/sub 广播变更、定时轮询兜底，提供"改配置→多实例分钟级甚至秒级生效"的可运行骨架。</p>
 *
 * <p>关键取舍：
 * <ul>
 *   <li>现有能力仍以 {@code @Value} 静态注入为准，不受本服务影响；新能力若需要热更新，
 *       显式调用 {@link #getBoolean}/{@link #getDouble} 等读取动态值（默认值与配置静态值保持一致）。</li>
 *   <li>默认关闭（{@code rag.config.hot-reload.enabled=false}）；关闭时全部读操作返回 default，
 *       写操作拒绝，不改变任何既有行为。</li>
 *   <li>Redis 不可用时降级到进程内内存（本地生效），并告警——配置能力故障不应让依赖它的能力崩掉。</li>
 * </ul>
 */
@Service
public class DynamicConfigService implements MessageListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicConfigService.class);

    private static final String CONFIG_KEY = "rag:dynamic-config";
    private static final String CHANNEL = "rag:config-changed";

    @Value("${rag.config.hot-reload.enabled:false}")
    private boolean enabled = false;

    /** 定时轮询周期（毫秒）；pub/sub 丢消息时的兜底。 */
    @Value("${rag.config.hot-reload.poll-ms:30000}")
    private long pollMs = 30000;

    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, String> local = new ConcurrentHashMap<>();
    private RedisMessageListenerContainer listenerContainer;

    public DynamicConfigService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 注册 pub/sub 监听（仅在开启时），容器启动时调用。 */
    @PostConstruct
    public void init() {
        if (!enabled) {
            LOGGER.info("【配置热更新】已关闭，动态配置读返回默认值");
            return;
        }
        try {
            listenerContainer = new RedisMessageListenerContainer();
            listenerContainer.setConnectionFactory(redisTemplate.getConnectionFactory());
            listenerContainer.addMessageListener(this, ChannelTopic.of(CHANNEL));
            listenerContainer.afterPropertiesSet();
            listenerContainer.start();
            pullFromRedis();
            LOGGER.info("【配置热更新】已启动 | channel={} | pollMs={}", CHANNEL, pollMs);
        } catch (Exception e) {
            LOGGER.warn("【配置热更新】启动失败，降级为进程内内存模式", e);
        }
    }

    @PreDestroy
    public void destroy() {
        if (listenerContainer != null) {
            try {
                listenerContainer.stop();
                listenerContainer.destroy();
            } catch (Exception ignore) {
                // 关闭时清理失败不影响进程退出
            }
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String payload = new String(message.getBody(), StandardCharsets.UTF_8);
            if (payload.startsWith("refresh")) {
                pullFromRedis();
            }
        } catch (Exception e) {
            LOGGER.warn("【配置热更新】处理变更消息失败", e);
        }
    }

    /** 定时兜底拉取；@Scheduled 的固定延迟由配置注入有难度，用固定间隔 + 开关判断。 */
    @Scheduled(fixedDelayString = "${rag.config.hot-reload.poll-ms:30000}")
    public void scheduledPull() {
        if (enabled) {
            pullFromRedis();
        }
    }

    private void pullFromRedis() {
        try {
            Map<Object, Object> entries = redisTemplate.opsForHash().entries(CONFIG_KEY);
            local.clear();
            entries.forEach((k, v) -> {
                if (k != null && v != null) {
                    local.put(String.valueOf(k), String.valueOf(v));
                }
            });
        } catch (Exception e) {
            LOGGER.warn("【配置热更新】从 Redis 拉取失败，沿用本地内存 | reason={}", e.getMessage());
        }
    }

    /** 更新一个动态配置并广播；多实例通过 pub/sub + 定时轮询同步。 */
    public void set(String key, String value) {
        if (!enabled) {
            throw new IllegalStateException("配置热更新未启用");
        }
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key 不能为空");
        }
        try {
            redisTemplate.opsForHash().put(CONFIG_KEY, key, value);
            redisTemplate.convertAndSend(CHANNEL, "refresh:" + key);
        } catch (Exception e) {
            // Redis 不可用：仅本地生效，可用性优先
            local.put(key, value);
            LOGGER.warn("【配置热更新】广播失败，仅本地生效 | key={} | reason={}", key, e.getMessage());
        }
    }

    public String get(String key, String defaultValue) {
        if (!enabled) return defaultValue;
        String v = local.get(key);
        return v == null ? defaultValue : v;
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String v = get(key, null);
        return v == null ? defaultValue : Boolean.parseBoolean(v);
    }

    public double getDouble(String key, double defaultValue) {
        String v = get(key, null);
        if (v == null) return defaultValue;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public int getInt(String key, int defaultValue) {
        String v = get(key, null);
        if (v == null) return defaultValue;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /** 当前生效的动态配置快照（过滤 key 名含 secret/key/password/token 的敏感项）。 */
    public Map<String, String> snapshot() {
        Map<String, String> view = new LinkedHashMap<>();
        local.forEach((k, v) -> {
            String lower = k.toLowerCase();
            if (lower.contains("secret") || lower.contains("password") || lower.contains("token")
                    || lower.endsWith("key")) {
                view.put(k, "***");
            } else {
                view.put(k, v);
            }
        });
        return Collections.unmodifiableMap(view);
    }

    public boolean isEnabled() { return enabled; }

    // ── 页面可配业务开关 ──────────────────────────────────────────────
    // 与 P2-10「配置热更新」总闸解耦：那套默认关闭、用于灰度/回滚时动态覆盖静态配置；
    // 这里服务于「管理员在页面上开关某个能力」，必须开箱即用，故不检查 enabled。
    // 读取优先 Redis（多实例一致），失败降级本地内存仍未命中则用调用方默认值。

    /** 读取一个页面开关；未配置或读取失败时返回 defaultValue。 */
    public String getSwitch(String key, String defaultValue) {
        if (key == null || key.isBlank()) return defaultValue;
        try {
            Object v = redisTemplate.opsForHash().get(CONFIG_KEY, key);
            if (v != null) return String.valueOf(v);
        } catch (Exception e) {
            LOGGER.debug("【业务开关】读取 Redis 失败，降级本地 | key={} | reason={}", key, e.getMessage());
        }
        String localValue = local.get(key);
        return localValue == null ? defaultValue : localValue;
    }

    public boolean getBooleanSwitch(String key, boolean defaultValue) {
        String v = getSwitch(key, null);
        return v == null ? defaultValue : Boolean.parseBoolean(v);
    }

    public int getIntSwitch(String key, int defaultValue) {
        String v = getSwitch(key, null);
        if (v == null) return defaultValue;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /** 写入一个页面开关并广播；Redis 不可用时仅本地生效。始终可用，不受 enabled 限制。 */
    public void setSwitch(String key, String value) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key 不能为空");
        }
        try {
            redisTemplate.opsForHash().put(CONFIG_KEY, key, value);
            redisTemplate.convertAndSend(CHANNEL, "refresh:" + key);
        } catch (Exception e) {
            local.put(key, value);
            LOGGER.warn("【业务开关】广播失败，仅本地生效 | key={} | reason={}", key, e.getMessage());
        }
    }
}
