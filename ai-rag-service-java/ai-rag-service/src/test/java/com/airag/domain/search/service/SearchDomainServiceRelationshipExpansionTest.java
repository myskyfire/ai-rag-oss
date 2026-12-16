package com.airag.domain.search.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.PythonHttpInvoker;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SearchDomainServiceRelationshipExpansionTest {

    @Test
    void shouldNotCallRelationshipGatewayWhenExpansionIsAbsent() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        SearchDomainService service = serviceWithRelationshipGateway(calls, new AtomicReference<>());
        SearchRequest request = new SearchRequest();
        List<SearchHitVO> baseline = List.of(hit("item-1", "基础命中"));

        List<SearchHitVO> result = append(service, request, baseline, List.of(101L));

        assertSame(baseline, result);
        assertEquals(0, calls.get());
    }

    @Test
    void shouldUseAuthorizedKbIdsAndDefaultsWhenAppendingCandidates() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Map<String, Object>> payload = new AtomicReference<>();
        SearchDomainService service = serviceWithRelationshipGateway(calls, payload);
        SearchRequest request = relationshipRequest();

        List<SearchHitVO> result = append(service, request,
                List.of(hit("item-1", "基础命中")), List.of(101L, 202L));

        assertEquals(1, calls.get());
        assertEquals(List.of("101", "202"), payload.get().get("kb_ids"));
        assertEquals("points-prd", payload.get().get("source_namespace"));
        assertEquals(List.of("story-3"), payload.get().get("anchor_entity_ids"));
        assertEquals(1, payload.get().get("max_hops"));
        assertEquals(50, payload.get().get("neighbor_limit"));
        assertEquals(50, payload.get().get("chunk_limit"));
        assertEquals(List.of("dependsOn"), payload.get().get("allowed_relations"));
        assertEquals(2, result.size());
        assertEquals("relationship", result.get(1).getMetadata().get("source"));
    }

    @Test
    void shouldDeduplicateByItemIdAndRetainRelationshipExplanationOnlyInStructuredView() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        SearchDomainService service = serviceWithRelationshipGateway(calls, new AtomicReference<>());
        SearchRequest request = relationshipRequest();
        SearchHitVO baseline = hit("item-relationship", "普通标题");

        List<SearchHitVO> merged = append(service, request, new ArrayList<>(List.of(baseline)), List.of(101L));
        assertEquals(1, merged.size());
        assertEquals("relationship", merged.get(0).getMetadata().get("source"));

        applyResultView(service, merged, "structured");
        assertEquals("story-3", merged.get(0).getMetadata().get("anchor"));
        assertEquals(List.of("dependsOn"), merged.get(0).getMetadata().get("relation"));

        applyResultView(service, merged, "snippet");
        assertNull(merged.get(0).getMetadata());
    }

    private SearchDomainService serviceWithRelationshipGateway(
            AtomicInteger calls, AtomicReference<Map<String, Object>> payloadCapture) {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setBaseUrl("http://python:9999");
        PythonHttpInvoker invoker = (url, payload, timeoutMs) -> {
            calls.incrementAndGet();
            payloadCapture.set(JSONUtil.parseObj(JSONUtil.toJsonStr(payload)));
            return Map.of("candidates", List.of(Map.of(
                    "item_id", "item-relationship",
                    "kb_id", "101",
                    "title", "关系正文",
                    "chunk_text", "通过关系召回的正文",
                    "anchor", "story-3",
                    "relation", List.of("dependsOn"),
                    "hop", 1,
                    "path", List.of("story-3", "story-2")
            )));
        };
        return new SearchDomainService(null, null, new PythonServiceGateway(invoker, properties),
                null, null, null, null);
    }

    private SearchRequest relationshipRequest() {
        SearchRequest request = new SearchRequest();
        SearchRequest.RelationshipExpansion expansion = new SearchRequest.RelationshipExpansion();
        expansion.setEnabled(true);
        expansion.setSourceNamespace("points-prd");
        expansion.setAnchorEntityIds(List.of("story-3"));
        expansion.setAllowedRelations(List.of("dependsOn"));
        request.setRelationshipExpansion(expansion);
        return request;
    }

    @SuppressWarnings("unchecked")
    private List<SearchHitVO> append(SearchDomainService service, SearchRequest request,
                                     List<SearchHitVO> baseline, List<Long> kbIds) throws Exception {
        Method method = SearchDomainService.class.getDeclaredMethod(
                "appendRelationshipCandidates", SearchRequest.class, List.class, List.class);
        method.setAccessible(true);
        return (List<SearchHitVO>) method.invoke(service, request, baseline, kbIds);
    }

    @SuppressWarnings("unchecked")
    private void applyResultView(SearchDomainService service, List<SearchHitVO> hits,
                                 String resultView) throws Exception {
        Method method = SearchDomainService.class.getDeclaredMethod(
                "applyResultView", List.class, String.class, List.class);
        method.setAccessible(true);
        method.invoke(service, hits, resultView, Collections.emptyList());
    }

    private SearchHitVO hit(String itemId, String title) {
        return new SearchHitVO(itemId, title, "基础正文", 0.8d);
    }
}
