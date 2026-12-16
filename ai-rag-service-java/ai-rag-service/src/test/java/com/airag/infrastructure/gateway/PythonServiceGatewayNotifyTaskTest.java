package com.airag.infrastructure.gateway;

import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class PythonServiceGatewayNotifyTaskTest {

    @Test
    void shouldCallNotifyEndpointWithNormalizedBaseUrl() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://localhost:8000/");
        properties.setCaller("notify-test");
        AtomicReference<String> urlRef = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            urlRef.set(url);
            payloadRef.set(new LinkedHashMap<>(payload));
            return Map.of("accepted", true);
        };
        PythonServiceGateway gateway = new PythonServiceGateway(invoker, properties);

        gateway.notifyTask("reindex-123");

        assertEquals(
                "http://localhost:8000/internal/tasks/notify",
                urlRef.get());
        assertEquals("notify-test", payloadRef.get().get("caller"));
        assertEquals("reindex-123", payloadRef.get().get("task_code"));
    }

    @Test
    void shouldSwallowNotifyFailuresForSchedulerRetry() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://localhost:8000");
        PythonHttpInvoker failingInvoker = (url, payload, timeoutMs) -> {
            throw new IllegalStateException("404 not found");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(failingInvoker, properties);

        assertDoesNotThrow(() -> gateway.notifyTask("reindex-404"));
    }
}
