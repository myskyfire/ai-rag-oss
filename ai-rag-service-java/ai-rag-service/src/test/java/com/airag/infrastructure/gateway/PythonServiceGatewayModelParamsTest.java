package com.airag.infrastructure.gateway;

import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonServiceGatewayModelParamsTest {

    private static final Map<String, Object> LLM_CONFIG = Map.of(
            "model_name", "qwen", "api_url", "http://llm/v1", "api_key", "test-key");

    private PythonServiceGateway gatewayWithCapture(AtomicReference<String> urlRef,
                                                    AtomicReference<Map<String, Object>> payloadRef) {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        properties.setCaller("llm-params-test");
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            urlRef.set(url);
            payloadRef.set(payload);
            return Map.of("route", "rag", "intent", "kb", "reason", "ok", "is_multihop", true);
        };
        return new PythonServiceGateway(invoker, properties);
    }

    @Test
    void shouldForwardLlmConfigForRouteQuery() {
        AtomicReference<String> urlRef = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonServiceGateway gateway = gatewayWithCapture(urlRef, payloadRef);

        assertEquals(false, gateway.routeQuery("知识库问题", LLM_CONFIG).isDirect());
        assertTrue(urlRef.get().endsWith("/internal/search/route"));
        assertEquals(LLM_CONFIG, payloadRef.get().get("model_params"));
    }

    @Test
    void shouldForwardLlmConfigForRouteIntent() {
        AtomicReference<String> urlRef = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonServiceGateway gateway = gatewayWithCapture(urlRef, payloadRef);

        assertTrue(gateway.routeIntent("知识库问题", null, LLM_CONFIG).isClassified());
        assertTrue(urlRef.get().endsWith("/internal/search/route"));
        assertEquals("intent", payloadRef.get().get("mode"));
        assertEquals(LLM_CONFIG, payloadRef.get().get("model_params"));
    }

    @Test
    void shouldForwardLlmConfigForMultiHop() {
        AtomicReference<String> urlRef = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonServiceGateway gateway = gatewayWithCapture(urlRef, payloadRef);

        assertTrue(gateway.isMultiHop("A 与 B 的关系", LLM_CONFIG));
        assertTrue(urlRef.get().endsWith("/internal/search/multihop"));
        assertEquals(LLM_CONFIG, payloadRef.get().get("model_params"));
    }

    @Test
    void shouldNotSendModelParamsWhenConfigMissing() {
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        PythonServiceGateway gateway = gatewayWithCapture(new AtomicReference<>(), payloadRef);

        gateway.routeQuery("知识库问题");
        assertEquals(null, payloadRef.get().get("model_params"));
        gateway.isMultiHop("A 与 B 的关系", Map.of());
        assertEquals(null, payloadRef.get().get("model_params"));
    }
}
