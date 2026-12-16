package com.airag.infrastructure.gateway;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PythonServiceGatewayGraphRecallTest {

    @Test
    void shouldMapGraphEntitySearchScoreFromMatchScore() {
        PythonServiceGateway gateway = gatewayWith((url, payload, timeoutMs) -> Map.of(
                "results", List.of(Map.of(
                        "item_id", "item-1",
                        "kb_id", "101",
                        "chunk_id", "chunk-1",
                        "chunk_text", "实体关联正文",
                        "match_score", 1.0
                ))
        ));

        List<SearchHitVO> hits = gateway.graphEntitySearch(List.of("101"), List.of("实体A"), 10);

        assertEquals(1, hits.size());
        SearchHitVO hit = hits.get(0);
        assertEquals("chunk-1", hit.getChunkId());
        assertNotNull(hit.getScore());
        assertEquals(1.0d, hit.getScore());
    }

    @Test
    void shouldPreferFusedScoreOverMatchScoreWhenBothPresent() {
        PythonServiceGateway gateway = gatewayWith((url, payload, timeoutMs) -> Map.of(
                "results", List.of(Map.of(
                        "item_id", "item-1",
                        "kb_id", "101",
                        "chunk_id", "chunk-1",
                        "chunk_text", "正文",
                        "fused_score", 0.88,
                        "match_score", 1.0
                ))
        ));

        List<SearchHitVO> hits = gateway.graphEntitySearch(List.of("101"), List.of("实体A"), 10);

        assertEquals(0.88d, hits.get(0).getScore());
    }

    @Test
    void shouldMapSubgraphChunkScoreAndChunkId() {
        PythonServiceGateway gateway = gatewayWith((url, payload, timeoutMs) -> Map.of(
                "chunks", List.of(Map.of(
                        "item_id", "item-1",
                        "kb_id", "101",
                        "chunk_id", "chunk-2",
                        "chunk_text", "子图正文",
                        "match_score", 0.95
                ))
        ));

        List<SearchHitVO> hits = gateway.graphSubgraphChunks("101", List.of("实体A"), 2, 10);

        assertEquals(1, hits.size());
        SearchHitVO hit = hits.get(0);
        assertEquals("chunk-2", hit.getChunkId());
        assertNotNull(hit.getScore());
        assertEquals(0.95d, hit.getScore());
    }

    private PythonServiceGateway gatewayWith(PythonHttpInvoker invoker) {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        properties.setCaller("graph-recall-test");
        return new PythonServiceGateway(invoker, properties);
    }
}
