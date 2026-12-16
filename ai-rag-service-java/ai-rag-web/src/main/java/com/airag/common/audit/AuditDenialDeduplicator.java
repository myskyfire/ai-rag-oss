package com.airag.common.audit;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * 审计拒绝事件去重器（G1，对标 WeKnora RBAC 拒绝 1 分钟滑动窗口去重）。
 *
 * <p>键为 {@code (actor, action, routeTemplate)}，只落路由模板不落原始 URL，
 * 使得同一操作者对同一类资源的连续拒绝在窗口内只落一条，防探测灌水。</p>
 *
 * <p>单实例内存窗口，不引入 Redis 依赖（增强总原则：复用现有基础设施、旁路降级）。
 * 使用懒清理：每次判定顺带扫描过期条目；进程重启窗口重置，属可接受边界。</p>
 */
@Component
public class AuditDenialDeduplicator {

    /** 去重窗口：1 分钟（对标 WeKnora 16-observability.md §4.3）。 */
    static final long WINDOW_MS = 60_000L;

    private final ConcurrentHashMap<String, Long> lastSeenMs = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepMs = new AtomicLong(0L);

    /**
     * 判断是否应当落库。
     *
     * @return true=首次或窗口已过，应落库；false=窗口内重复，抑制
     */
    public boolean shouldRecord(Long actorUserId, String action, String routeTemplate) {
        long now = System.currentTimeMillis();
        sweepIfDue(now);
        String key = buildKey(actorUserId, action, routeTemplate);
        Long previous = lastSeenMs.get(key);
        if (previous != null && now - previous < WINDOW_MS) {
            return false;
        }
        lastSeenMs.put(key, now);
        return true;
    }

    private static String buildKey(Long actorUserId, String action, String routeTemplate) {
        String actor = actorUserId == null ? "anon" : actorUserId.toString();
        String act = action == null ? "" : action;
        String route = routeTemplate == null ? "" : routeTemplate;
        return actor + '|' + act + '|' + route;
    }

    /** 懒清理：距上次扫描超过一个窗口才扫一次，避免每次请求都全表扫描。 */
    private void sweepIfDue(long now) {
        long last = lastSweepMs.get();
        if (now - last < WINDOW_MS) {
            return;
        }
        if (!lastSweepMs.compareAndSet(last, now)) {
            return;
        }
        long cutoff = now - WINDOW_MS;
        lastSeenMs.entrySet().removeIf(e -> {
            Long ts = e.getValue();
            return ts == null || ts < cutoff;
        });
    }

    /** 仅供单测：清空窗口状态。 */
    void clear() {
        lastSeenMs.clear();
        lastSweepMs.set(0L);
    }
}
