package com.airag.common.audit;

import com.airag.domain.enums.AuditOutcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计 outcome 六态枚举测试（G1）。
 */
class AuditOutcomeTest {

    @Test
    void sixStatesPresent() {
        assertEquals(6, AuditOutcome.values().length);
    }

    @Test
    void successDerivedFromOutcome() {
        assertTrue(AuditOutcome.SUCCESS.isSuccess());
        assertTrue(AuditOutcome.ACCEPTED.isSuccess());
        assertFalse(AuditOutcome.DENIED.isSuccess());
        assertFalse(AuditOutcome.FAILED.isSuccess());
        assertFalse(AuditOutcome.PARTIAL.isSuccess());
        assertFalse(AuditOutcome.CANCELED.isSuccess());

        assertTrue(AuditOutcome.isSuccess("success"));
        assertTrue(AuditOutcome.isSuccess("ACCEPTED"));
        assertFalse(AuditOutcome.isSuccess("denied"));
        assertFalse(AuditOutcome.isSuccess(null));
        assertFalse(AuditOutcome.isSuccess("unknown"));
    }

    @Test
    void fromCodeIsCaseInsensitiveAndTolerant() {
        assertEquals(AuditOutcome.DENIED, AuditOutcome.fromCodeOrNull("Denied"));
        assertNull(AuditOutcome.fromCodeOrNull(null));
        assertNull(AuditOutcome.fromCodeOrNull(""));
        assertNull(AuditOutcome.fromCodeOrNull("nope"));
    }

    @Test
    void codesMatchWeKnoraVocabulary() {
        assertEquals("success", AuditOutcome.SUCCESS.getCode());
        assertEquals("accepted", AuditOutcome.ACCEPTED.getCode());
        assertEquals("denied", AuditOutcome.DENIED.getCode());
        assertEquals("failed", AuditOutcome.FAILED.getCode());
        assertEquals("partial", AuditOutcome.PARTIAL.getCode());
        assertEquals("canceled", AuditOutcome.CANCELED.getCode());
    }
}
