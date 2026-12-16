package com.airag.infrastructure.observability;

import java.lang.reflect.Field;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 异步 trace 续接测试（G2）：验证工具 span 能显式挂靠到 Agent 根 span，
 * 修复 SSE 跨线程导致的父子链断点。
 */
class AgentObservabilityParentLinkTest {

    private AgentObservability obs;

    @BeforeEach
    void enable() throws Exception {
        obs = new AgentObservability();
        Field enabled = AgentObservability.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(obs, true);
    }

    @Test
    void childSpanCarriesExplicitParent() {
        String parentSpanId = ObservabilityIds.newSpanId();
        String traceId = ObservabilityIds.traceId("req-abc");
        GenAiSpan child = obs.startWithParent("rag.tool.search_kb", "INTERNAL", traceId, parentSpanId);

        assertEquals(traceId, child.getTraceId(), "子 span 必须与根在同一 trace");
        assertEquals(parentSpanId, child.getParentSpanId(), "子 span 必须显式挂靠根 spanId");
        assertNotEquals(parentSpanId, child.getSpanId());
    }

    @Test
    void blankParentDegradesToRoot() {
        GenAiSpan root = obs.startWithParent("rag.tool.x", "INTERNAL", "req-abc", null);
        assertNull(root.getParentSpanId(), "无父 spanId 时降级为 root");

        GenAiSpan blankParent = obs.startWithParent("rag.tool.y", "INTERNAL", "req-abc", "  ");
        assertNull(blankParent.getParentSpanId());
    }

    @Test
    void disabledReturnsNoopSpanWithNoParent() {
        try {
            Field enabled = AgentObservability.class.getDeclaredField("enabled");
            enabled.setAccessible(true);
            enabled.setBoolean(obs, false);
        } catch (Exception ignored) {
        }
        GenAiSpan span = obs.startWithParent("rag.tool.x", "INTERNAL", "req-abc", "someparent");
        assertFalse(span.isEnabled());
        assertTrue(span.getName().equals("rag.tool.x"));
    }

    @Test
    void siblingToolsShareSameTraceButDistinctSpans() {
        String traceId = ObservabilityIds.traceId("req-shared");
        String parent = ObservabilityIds.newSpanId();
        GenAiSpan a = obs.startWithParent("rag.tool.a", "INTERNAL", traceId, parent);
        GenAiSpan b = obs.startWithParent("rag.tool.b", "INTERNAL", traceId, parent);

        assertEquals(a.getTraceId(), b.getTraceId(), "同一请求的工具 span 落在同一 trace");
        assertEquals(parent, a.getParentSpanId());
        assertEquals(parent, b.getParentSpanId());
        assertNotEquals(a.getSpanId(), b.getSpanId(), "两个工具 span 各自独立");
    }
}
