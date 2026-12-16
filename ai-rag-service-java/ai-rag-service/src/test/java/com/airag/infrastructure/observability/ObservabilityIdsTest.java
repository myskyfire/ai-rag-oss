package com.airag.infrastructure.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * OTel traceId 规范化测试。
 *
 * <p>Java 与 Python 两侧必须用同一算法，否则同一请求两端的 span 会落在不同 trace。
 * 本测试固化 Java 侧行为，Python 侧有对应的 test_observability.py。</p>
 */
class ObservabilityIdsTest {

    @Test
    void uuidBecomes32HexLowercase() {
        String uuid = UUID.randomUUID().toString();
        String normalized = ObservabilityIds.traceId(uuid);
        assertEquals(32, normalized.length());
        assertEquals(uuid.replace("-", ""), normalized);
    }

    @Test
    void uppercaseUuidAlsoNormalizes() {
        String uuid = UUID.randomUUID().toString().toUpperCase();
        assertEquals(uuid.replace("-", "").toLowerCase(), ObservabilityIds.traceId(uuid));
    }

    @Test
    void nonUuidIsDeterministicSha256Prefix() {
        String raw = "my-custom-trace-id";
        assertEquals(32, ObservabilityIds.traceId(raw).length());
        assertEquals(ObservabilityIds.traceId(raw), ObservabilityIds.traceId(raw));
        assertNotEquals(ObservabilityIds.traceId(raw), ObservabilityIds.traceId("other"));
    }

    @Test
    void blankGeneratesValidTraceId() {
        String generated = ObservabilityIds.traceId(null);
        assertEquals(32, generated.length());
        assertTrue(generated.matches("^[0-9a-f]{32}$"));
    }

    @Test
    void spanIdIs16Hex() {
        assertTrue(ObservabilityIds.newSpanId().matches("^[0-9a-f]{16}$"));
    }
}
