package com.airag.domain.resilience;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 轻量熔断器（P2-9）：CLOSED / OPEN / HALF_OPEN 三态，替代裸 try-catch 降级。
 *
 * <p>为什么自研而不引 Resilience4j：项目既有风格是"默认关闭 + 零新外部依赖"，
 * 本能力只需三态 + 失败率滑窗 + 半开探测，自研可完全掌控语义并单测覆盖，
 * 避免为一个调用点引入整套依赖。若将来多处需要（重试/限流/舱壁组合），再迁移到
 * Resilience4j，接口 {@link #call} 保持不变即可。</p>
 *
 * <p>状态机：
 * <ul>
 *   <li>CLOSED：统计最近 N 次调用结果；失败率 ≥ 阈值 → OPEN；</li>
 *   <li>OPEN：期间所有调用快速失败（抛 {@link CircuitOpenException}），不触达依赖；
 *       冷却时间到 → HALF_OPEN；</li>
 *   <li>HALF_OPEN：放 {@code halfOpenProbes} 次探测调用；全部成功 → CLOSED，
 *       任一失败 → 重新 OPEN（重置冷却）。</li>
 * </ul>
 *
 * <p>线程安全：状态与统计用 synchronized 保护；外部依赖调用在锁外执行，避免阻塞并发调用。</p>
 */
public class ResilienceCircuitBreaker {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResilienceCircuitBreaker.class);

    public enum State { CLOSED, OPEN, HALF_OPEN }

    /** 熔断打开时抛出的异常，调用方据此走降级分支。 */
    public static class CircuitOpenException extends RuntimeException {
        public CircuitOpenException(String name) {
            super("circuit breaker OPEN: " + name);
        }
    }

    private final String name;
    private final int failureRateWindow;
    private final double failureRateThreshold;
    private final long cooldownMs;
    private final int halfOpenProbes;
    private final boolean enabled;

    private State state = State.CLOSED;
    private final Deque<Boolean> results = new ArrayDeque<>();
    private long openedAtMs = 0;
    private final AtomicInteger halfOpenInFlight = new AtomicInteger(0);
    private final AtomicInteger halfOpenSucceeded = new AtomicInteger(0);

    public ResilienceCircuitBreaker(String name, boolean enabled, int failureRateWindow,
                                    double failureRateThreshold, long cooldownMs, int halfOpenProbes) {
        this.name = name;
        this.enabled = enabled;
        this.failureRateWindow = Math.max(1, failureRateWindow);
        this.failureRateThreshold = failureRateThreshold;
        this.cooldownMs = Math.max(1, cooldownMs);
        this.halfOpenProbes = Math.max(1, halfOpenProbes);
    }

    /** 关闭时直通底层调用，不做任何统计或拦截。 */
    public <T> T call(ThrowingSupplier<T> supplier) throws Exception {
        if (!enabled) {
            return supplier.get();
        }
        beforeCall();
        try {
            T result = supplier.get();
            onSuccess();
            return result;
        } catch (Throwable e) {
            onFailure();
            throw e;
        }
    }

    /** 调用前检查是否允许；OPEN 时快速失败，冷却到则转 HALF_OPEN。 */
    private synchronized void beforeCall() {
        if (state == State.OPEN) {
            if (System.currentTimeMillis() - openedAtMs >= cooldownMs) {
                transition(State.HALF_OPEN);
                halfOpenInFlight.set(0);
                halfOpenSucceeded.set(0);
            } else {
                throw new CircuitOpenException(name);
            }
        }
        if (state == State.HALF_OPEN) {
            if (halfOpenInFlight.get() >= halfOpenProbes) {
                throw new CircuitOpenException(name);
            }
            halfOpenInFlight.incrementAndGet();
        }
    }

    private synchronized void onSuccess() {
        if (state == State.HALF_OPEN) {
            int succeeded = halfOpenSucceeded.incrementAndGet();
            if (succeeded >= halfOpenProbes) {
                transition(State.CLOSED);
                results.clear();
            }
        } else if (state == State.CLOSED) {
            results.addLast(Boolean.TRUE);
            trim();
        }
    }

    private synchronized void onFailure() {
        if (state == State.HALF_OPEN) {
            open("half-open probe failed");
        } else if (state == State.CLOSED) {
            results.addLast(Boolean.FALSE);
            trim();
            if (failureRate() >= failureRateThreshold) {
                open("failure rate >= threshold");
            }
        }
    }

    private double failureRate() {
        if (results.isEmpty()) return 0d;
        int failures = 0;
        for (Boolean ok : results) {
            if (!Boolean.TRUE.equals(ok)) failures++;
        }
        return (double) failures / results.size();
    }

    private void trim() {
        while (results.size() > failureRateWindow) {
            results.removeFirst();
        }
    }

    private void open(String reason) {
        state = State.OPEN;
        openedAtMs = System.currentTimeMillis();
        results.clear();
        LOGGER.warn("【熔断】{} 打开 | reason={} | cooldownMs={}", name, reason, cooldownMs);
    }

    private void transition(State next) {
        LOGGER.info("【熔断】{} 状态切换 {} -> {}", name, state, next);
        state = next;
    }

    public synchronized State state() { return state; }

    /** 供测试/观测：当前滑窗失败率。 */
    public synchronized double currentFailureRate() { return failureRate(); }

    @FunctionalInterface
    public interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
