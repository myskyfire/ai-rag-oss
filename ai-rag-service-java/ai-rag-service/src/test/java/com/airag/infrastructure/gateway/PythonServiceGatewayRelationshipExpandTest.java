package com.airag.infrastructure.gateway;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonServiceGatewayRelationshipExpandTest {

    @Test
    void shouldMapControlledRelationshipCandidate() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        properties.setCaller("relationship-test");
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> Map.of(
                "candidates", List.of(Map.of(
                        "item_id", "item-1",
                        "kb_id", "101",
                        "title", "关联知识",
                        "chunk_text", "关联正文",
                        "anchor", "story-3",
                        "relation", List.of("dependsOn"),
                        "hop", 1,
                        "path", List.of("story-3", "story-2")
                ))
        );
        PythonServiceGateway gateway = new PythonServiceGateway(invoker, properties);

        List<SearchHitVO> hits = gateway.relationshipExpand(
                List.of("101"), "points-prd", List.of("story-3"), 1, 20, 20, List.of("dependsOn"));

        assertEquals(1, hits.size());
        SearchHitVO hit = hits.get(0);
        assertEquals("item-1", hit.getItemId());
        assertEquals("关联正文", hit.getSnippet());
        assertEquals(1.0d, hit.getScore());
        assertEquals("relationship", hit.getMetadata().get("source"));
        assertEquals("story-3", hit.getMetadata().get("anchor"));
        assertEquals(List.of("dependsOn"), hit.getMetadata().get("relation"));
    }

    @Test
    void shouldSkipMalformedCandidatesAndNeverCallForIncompleteRequest() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        PythonHttpInvoker malformedInvoker = (url, payload, timeoutMs) -> Map.of(
                "candidates", List.of(Map.of("item_id", "item-1"), "not-a-map")
        );
        PythonServiceGateway gateway = new PythonServiceGateway(malformedInvoker, properties);

        assertTrue(gateway.relationshipExpand(
                List.of("101"), "points-prd", List.of("story-3"), 1, 20, 20, null).isEmpty());

        PythonHttpInvoker failIfCalled = (url, payload, timeoutMs) -> {
            throw new AssertionError("incomplete relationship request must not call Python");
        };
        PythonServiceGateway noCallGateway = new PythonServiceGateway(failIfCalled, properties);
        assertTrue(noCallGateway.relationshipExpand(
                List.of(), "points-prd", List.of("story-3"), 1, 20, 20, null).isEmpty());
    }

    @Test
    void shouldFallbackToEmptyCandidatesWhenPythonFails() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        PythonHttpInvoker failingInvoker = (url, payload, timeoutMs) -> {
            throw new IllegalStateException("neo4j unavailable");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(failingInvoker, properties);

        assertTrue(gateway.relationshipExpand(
                List.of("101"), "points-prd", List.of("story-3"), 1, 20, 20, null).isEmpty());
    }

    @Test
    void shouldForwardGraphSourceFilterAndPreserveDefaultInferredMode() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        properties.setCaller("graph-test");
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> payloadRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            assertTrue(url.endsWith("/internal/search/graph/full_graph"));
            payloadRef.set(payload);
            return Map.of("nodes", List.of(), "edges", List.of());
        };
        PythonServiceGateway gateway = new PythonServiceGateway(invoker, properties);

        gateway.graphFullGraph("101", "declared", "points-prd");
        assertEquals("101", payloadRef.get().get("kb_id"));
        assertEquals("declared", payloadRef.get().get("source_kind"));
        assertEquals("points-prd", payloadRef.get().get("source_namespace"));

        gateway.graphFullGraph("101");
        assertEquals("inferred", payloadRef.get().get("source_kind"));
        assertTrue(!payloadRef.get().containsKey("source_namespace"));
    }

    @Test
    void shouldFallbackToEmptyGraphWhenPythonFails() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        PythonHttpInvoker failingInvoker = (url, payload, timeoutMs) -> {
            throw new IllegalStateException("neo4j unavailable");
        };
        PythonServiceGateway gateway = new PythonServiceGateway(failingInvoker, properties);

        Map<String, Object> graph = gateway.graphFullGraph("101", "all", null);

        assertTrue(((List<?>) graph.get("nodes")).isEmpty());
        assertTrue(((List<?>) graph.get("edges")).isEmpty());
    }

    @Test
    void shouldForwardRelationshipManifestRequestsAndFallbackSafely() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        java.util.concurrent.atomic.AtomicReference<String> urlRef = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> payloadRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            urlRef.set(url);
            payloadRef.set(payload);
            return Map.of("accepted", true, "dry_run", true);
        };
        PythonServiceGateway gateway = new PythonServiceGateway(invoker, properties);
        Map<String, Object> manifest = Map.of("kbId", "101", "sourceNamespace", "points-prd");

        assertTrue((Boolean) gateway.validateRelationshipSource(manifest).get("accepted"));
        assertTrue(urlRef.get().endsWith("/internal/relationship-sources/validate"));
        assertEquals(manifest, payloadRef.get().get("manifest"));
        assertTrue(!payloadRef.get().containsKey("dryRun"));

        gateway.syncRelationshipSource(manifest, true);
        assertTrue(urlRef.get().endsWith("/internal/relationship-sources/sync"));
        assertEquals(true, payloadRef.get().get("dryRun"));

        PythonServiceGateway fallbackGateway = new PythonServiceGateway(
                (url, payload, timeoutMs) -> { throw new IllegalStateException("unavailable"); }, properties);
        Map<String, Object> failure = fallbackGateway.syncRelationshipSource(manifest, false);
        assertEquals(false, failure.get("accepted"));
        assertTrue(((List<?>) failure.get("errors")).contains("relationship source service unavailable"));
    }
}
