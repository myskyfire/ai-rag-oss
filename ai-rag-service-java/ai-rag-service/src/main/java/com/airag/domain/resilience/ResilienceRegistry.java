package com.airag.domain.resilience;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 熔断器注册中心（P2-9）：按依赖名提供独立熔断器实例，统一读配置。
 *
 * <p>默认关闭（{@code rag.resilience.enabled=false}）：关闭时所有 call 直通，
 * 不改变既有行为。开启后每个依赖有独立状态，避免一个依赖故障拖垮其他依赖。</p>
 */
@Component
public class ResilienceRegistry {

    @Value("${rag.resilience.enabled:false}")
    private boolean enabled = false;

    @Value("${rag.resilience.failure-rate-window:20}")
    private int failureRateWindow = 20;

    @Value("${rag.resilience.failure-rate-threshold:0.6}")
    private double failureRateThreshold = 0.6;

    @Value("${rag.resilience.cooldown-ms:30000}")
    private long cooldownMs = 30000;

    @Value("${rag.resilience.half-open-probes:3}")
    private int halfOpenProbes = 3;

    private final Map<String, ResilienceCircuitBreaker> breakers = new ConcurrentHashMap<>();

    /** 常用依赖名常量。 */
    public static final String LLM = "llm";
    public static final String RERANK = "rerank";
    public static final String WEB_SEARCH = "websearch";

    public ResilienceCircuitBreaker get(String dependency) {
        return breakers.computeIfAbsent(dependency, name -> new ResilienceCircuitBreaker(
                name, enabled, failureRateWindow, failureRateThreshold, cooldownMs, halfOpenProbes));
    }

    public boolean isEnabled() { return enabled; }
}
