package com.airag.infrastructure.gateway;

import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonServiceGatewayHydeTest {

    @Test
    void shouldForwardLlmModelParamsToHydeEndpoint() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        properties.setCaller("hyde-test");
        AtomicReference<String> urlRef = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            urlRef.set(url);
            payloadRef.set(payload);
            return Map.of("hypothetical_doc", "假设答案文档");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(invoker, properties);

        String doc = gateway.hyde("如何排查超时", Map.of(
                "model_name", "qwen",
                "api_url", "http://llm/v1",
                "api_key", "test-key",
                "max_tokens", 256));

        assertEquals("假设答案文档", doc);
        assertTrue(urlRef.get().endsWith("/internal/search/hyde"));
        assertEquals("如何排查超时", payloadRef.get().get("query"));
        assertEquals("qwen", ((Map<?, ?>) payloadRef.get().get("model_params")).get("model_name"));
        assertEquals("http://llm/v1", ((Map<?, ?>) payloadRef.get().get("model_params")).get("api_url"));
    }

    @Test
    void shouldSkipPythonCallWhenLlmConfigMissing() {
        PythonServiceProperties properties = new PythonServiceProperties();
        PythonHttpInvoker failIfCalled = (url, payload, timeoutMs) -> {
            throw new AssertionError("missing model_params must not call Python");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(failIfCalled, properties);

        assertEquals("", gateway.hyde("如何排查超时", null));
        assertEquals("", gateway.hyde("如何排查超时", Map.of()));
        assertEquals("", gateway.hyde("如何排查超时"));
    }

    @Test
    void shouldFallbackToEmptyWhenPythonFails() {
        PythonServiceProperties properties = new PythonServiceProperties();
        PythonHttpInvoker failingInvoker = (url, payload, timeoutMs) -> {
            throw new IllegalStateException("python unavailable");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(failingInvoker, properties);

        assertEquals("", gateway.hyde("如何排查超时", Map.of("model_name", "qwen", "api_url", "http://llm/v1")));
    }
}
