package com.airag.domain.resilience;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResilienceCircuitBreakerTest {

    private ResilienceCircuitBreaker breaker(boolean enabled, int window, double threshold,
                                             long cooldownMs, int probes) {
        return new ResilienceCircuitBreaker("test", enabled, window, threshold, cooldownMs, probes);
    }

    @Test
    @DisplayName("关闭时直通：即使一直失败也不打开")
    void disabledPassThrough() throws Exception {
        ResilienceCircuitBreaker b = breaker(false, 3, 0.6, 1000, 1);
        for (int i = 0; i < 10; i++) {
            assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException("boom"); }));
        }
        assertEquals(ResilienceCircuitBreaker.State.CLOSED, b.state());
    }

    @Test
    @DisplayName("CLOSED：失败率达阈值后打开")
    void opensOnFailureRate() throws Exception {
        ResilienceCircuitBreaker b = breaker(true, 4, 0.5, 30_000, 1);
        b.call(() -> "ok");                       // 窗口 [ok] -> 0
        assertEquals(ResilienceCircuitBreaker.State.CLOSED, b.state());
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        // 窗口 [ok, fail] -> 0.5 >= 0.5，打开
        assertEquals(ResilienceCircuitBreaker.State.OPEN, b.state());
    }

    @Test
    @DisplayName("OPEN：冷却期内快速失败，不触达依赖")
    void openFailsFast() {
        ResilienceCircuitBreaker b = breaker(true, 2, 0.5, 60_000, 1);
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        assertEquals(ResilienceCircuitBreaker.State.OPEN, b.state());
        final int[] calls = {0};
        assertThrows(ResilienceCircuitBreaker.CircuitOpenException.class,
            () -> b.call(() -> { calls[0]++; return "ok"; }));
        assertEquals(0, calls[0], "OPEN 时底层依赖不应被调用");
    }

    @Test
    @DisplayName("冷却到后进入 HALF_OPEN，探测全成功则恢复 CLOSED")
    void halfOpenRecovers() throws Exception {
        ResilienceCircuitBreaker b = breaker(true, 2, 0.5, 1, 1);
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        assertEquals(ResilienceCircuitBreaker.State.OPEN, b.state());
        Thread.sleep(20);
        String result = b.call(() -> "recovered");
        assertEquals("recovered", result);
        assertEquals(ResilienceCircuitBreaker.State.CLOSED, b.state());
    }

    @Test
    @DisplayName("HALF_OPEN 探测失败则重新打开")
    void halfOpenFailureReopens() throws Exception {
        ResilienceCircuitBreaker b = breaker(true, 2, 0.5, 1, 1);
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException(); }));
        Thread.sleep(20);
        assertThrows(RuntimeException.class, () -> b.call(() -> { throw new RuntimeException("probe fail"); }));
        assertEquals(ResilienceCircuitBreaker.State.OPEN, b.state());
    }
}
