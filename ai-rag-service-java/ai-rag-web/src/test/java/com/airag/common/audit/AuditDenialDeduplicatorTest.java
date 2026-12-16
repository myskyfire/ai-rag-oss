package com.airag.common.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拒绝事件去重器测试（G1，1 分钟滑动窗口）。
 */
class AuditDenialDeduplicatorTest {

    @BeforeEach
    void setUp() {
        new AuditDenialDeduplicator().clear(); // 类级窗口是实例状态，这里只确保无残留引用
    }

    @Test
    void firstOccurrenceIsRecorded() {
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
    }

    @Test
    void sameKeyWithinWindowIsSuppressed() {
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
        assertFalse(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
        assertFalse(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
    }

    @Test
    void differentActorOrRouteIsNotSuppressed() {
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
        assertTrue(dedup.shouldRecord(8L, "access.denied", "/rag/kbs/{id}"), "不同 actor 独立计数");
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/items/{id}"), "不同资源模板独立计数");
    }

    @Test
    void anonymousActorUsesStableKey() {
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        assertTrue(dedup.shouldRecord(null, "access.denied", "/rag/kbs/{id}"));
        assertFalse(dedup.shouldRecord(null, "access.denied", "/rag/kbs/{id}"));
    }

    @Test
    void expiredWindowAllowsAgain() throws Exception {
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"));
        // 用反射把窗口回拨到过期，避免真实等待 60 秒
        java.lang.reflect.Field f = AuditDenialDeduplicator.class.getDeclaredField("lastSeenMs");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.concurrent.ConcurrentHashMap<String, Long> map =
            (java.util.concurrent.ConcurrentHashMap<String, Long>) f.get(dedup);
        for (String k : map.keySet()) {
            map.put(k, System.currentTimeMillis() - AuditDenialDeduplicator.WINDOW_MS - 1);
        }
        assertTrue(dedup.shouldRecord(7L, "access.denied", "/rag/kbs/{id}"), "窗口过期后允许再次落库");
    }
}
