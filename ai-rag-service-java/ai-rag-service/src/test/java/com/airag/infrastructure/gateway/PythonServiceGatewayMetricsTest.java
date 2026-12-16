package com.airag.infrastructure.gateway;

import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证 PythonServiceGateway 的调用耗时埋点：
 * 成功/失败调用各按 path+outcome 维度记录到 Timer，失败不改变原有异常语义。
 */
class PythonServiceGatewayMetricsTest {

    private PythonServiceProperties props() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://localhost:8000");
        return properties;
    }

    @Test
    void shouldRecordTimerOnSuccessWithPathAndOutcomeTags() {
        MeterRegistry registry = new SimpleMeterRegistry();
        PythonServiceGateway gateway = new PythonServiceGateway(
                (url, payload, timeoutMs) -> Map.of("route", "rag", "reason", "test"), props(), registry);

        gateway.routeQuery("测试问题");

        assertEquals(1L, registry.find("rag.python.call")
                .tag("path", "/internal/search/route")
                .tag("outcome", "success")
                .timer().count());
    }

    @Test
    void shouldRecordTimerWithErrorOutcomeAndRethrowBizException() {
        MeterRegistry registry = new SimpleMeterRegistry();
        PythonServiceGateway gateway = new PythonServiceGateway(
                (url, payload, timeoutMs) -> { throw new RuntimeException("boom"); }, props(), registry);

        assertThrows(com.airag.common.exception.BizException.class, () -> gateway.routeQuery("测试问题"));

        assertEquals(1L, registry.find("rag.python.call")
                .tag("path", "/internal/search/route")
                .tag("outcome", "error")
                .timer().count());
    }

    @Test
    void shouldRecordTimerWhenBodyIsNull() {
        MeterRegistry registry = new SimpleMeterRegistry();
        PythonServiceGateway gateway = new PythonServiceGateway(
                (url, payload, timeoutMs) -> null, props(), registry);

        assertThrows(com.airag.common.exception.BizException.class, () -> gateway.rewriteQuery("测试问题"));

        assertEquals(1L, registry.find("rag.python.call")
                .tag("path", "/internal/search/rewrite")
                .tag("outcome", "error")
                .timer().count());
    }

    @Test
    void twoCallPathsShouldProduceSeparateTimerSeries() {
        MeterRegistry registry = new SimpleMeterRegistry();
        PythonServiceGateway gateway = new PythonServiceGateway((url, payload, timeoutMs) -> {
            if (url.contains("rewrite")) {
                return Map.of("rewritten_query", "改写后");
            }
            return Map.of("route", "rag");
        }, props(), registry);

        gateway.rewriteQuery("q");
        gateway.routeQuery("q");

        assertEquals(1L, registry.find("rag.python.call")
                .tag("path", "/internal/search/rewrite").timer().count());
        assertEquals(1L, registry.find("rag.python.call")
                .tag("path", "/internal/search/route").timer().count());
    }

    @Test
    void shouldWorkWithoutMeterRegistryForLegacyTests() {
        // 两参构造器：埋点 no-op，但业务逻辑不受影响
        PythonServiceGateway gateway = new PythonServiceGateway(
                (url, payload, timeoutMs) -> Map.of("route", "direct", "reason", "greeting"), props());

        assertEquals(true, gateway.routeQuery("你好").isDirect());
    }
}
