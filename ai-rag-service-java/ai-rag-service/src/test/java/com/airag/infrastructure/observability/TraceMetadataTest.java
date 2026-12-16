package com.airag.infrastructure.observability;

import com.airag.common.trace.TraceMetadataHolder;
import com.airag.common.trace.TraceMetadataParser;
import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G8 业务 trace 元数据：解析约束 + span 合并 + 内置字段优先。 */
class TraceMetadataTest {

    @AfterEach
    void cleanup() {
        TraceMetadataHolder.clear();
    }

    @Test
    void parsesJsonObjectScalars() {
        Map<String, String> parsed = TraceMetadataParser.parse(
            "{\"team\":\"rag-core\",\"env\":\"prod\",\"retries\":3}");
        assertEquals("rag-core", parsed.get("team"));
        assertEquals("prod", parsed.get("env"));
        assertEquals("3", parsed.get("retries"));
    }

    @Test
    void parsesKeyValuePairs() {
        Map<String, String> parsed = TraceMetadataParser.parse("team=rag-core, env=prod");
        assertEquals("rag-core", parsed.get("team"));
        assertEquals("prod", parsed.get("env"));
    }

    @Test
    void filtersBuiltinPrefixAndCleansValue() {
        Map<String, String> parsed = TraceMetadataParser.parse(
            "gen_ai.request.model=gpt-4,rag.query.route=L2,trace_id=evil,team=rag\ncore");
        assertFalse(parsed.containsKey("gen_ai.request.model"));
        assertFalse(parsed.containsKey("rag.query.route"));
        assertFalse(parsed.containsKey("trace_id"));
        assertEquals("rag core", parsed.get("team"), "换行应被清理为空格");
    }

    @Test
    void capsKeyCount() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            if (i > 0) sb.append(',');
            sb.append("k").append(i).append("=v").append(i);
        }
        Map<String, String> parsed = TraceMetadataParser.parse(sb.toString());
        assertTrue(parsed.size() <= TraceMetadataParser.MAX_KEYS);
        assertEquals(TraceMetadataParser.MAX_KEYS, parsed.size());
    }

    @Test
    void malformedHeaderDegradesToEmpty() {
        assertTrue(TraceMetadataParser.parse(null).isEmpty());
        assertTrue(TraceMetadataParser.parse("   ").isEmpty());
        assertTrue(TraceMetadataParser.parse("no-equals-sign").isEmpty());
    }

    @Test
    void mergedIntoSpanWithRagMetaPrefix() throws Exception {
        AgentObservability obs = new AgentObservability();
        Field enabled = AgentObservability.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(obs, true);

        TraceMetadataHolder.set(Map.of("team", "rag-core", "env", "prod"));
        GenAiSpan span = obs.start("rag.retrieval", "INTERNAL", "req-1");

        assertEquals("rag-core", span.getAttributes().get("rag.meta.team"));
        assertEquals("prod", span.getAttributes().get("rag.meta.env"));
    }
}
