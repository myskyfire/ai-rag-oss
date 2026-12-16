package com.airag.common.audit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 路由模板归一化测试（G1 拒绝记录防灌水）。
 */
class RouteTemplateResolverTest {

    @Test
    void prefersSpringBestMatchingPattern() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rag/kbs/123");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/rag/kbs/{kbId}");
        assertEquals("/rag/kbs/{kbId}", RouteTemplateResolver.resolve(request));
    }

    @Test
    void fallsBackToNormalizeWhenNoPatternAttribute() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rag/kbs/123/chunks/456");
        assertEquals("/rag/kbs/{id}/chunks/{id}", RouteTemplateResolver.resolve(request));
    }

    @Test
    void normalizesUuidSegments() {
        String uuid = "550e8400-e29b-41d4-a716-446655440000";
        assertEquals("/rag/items/{uuid}", RouteTemplateResolver.normalize("/rag/items/" + uuid));
    }

    @Test
    void differentIdsCollapseToSameTemplateForDedupKey() {
        String a = RouteTemplateResolver.normalize("/rag/kbs/111");
        String b = RouteTemplateResolver.normalize("/rag/kbs/999");
        assertEquals(a, b, "不同 ID 必须归一到同一模板，去重键才能生效");
    }

    @Test
    void stripsQueryString() {
        assertEquals("/rag/kbs/{id}", RouteTemplateResolver.normalize("/rag/kbs/123?secret=abc"));
    }

    @Test
    void blankPathDegradesToUnknown() {
        assertEquals("unknown", RouteTemplateResolver.normalize(null));
        assertEquals("unknown", RouteTemplateResolver.normalize("  "));
    }
}
