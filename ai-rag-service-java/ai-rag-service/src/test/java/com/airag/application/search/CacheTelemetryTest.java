package com.airag.application.search;

import com.airag.domain.enums.CacheStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G4 缓存可观测：前缀短指纹 + 五态枚举兼容。 */
class CacheTelemetryTest {

    @Test
    void fingerprintIsDeterministicAndBounded() {
        String fp = AskUseCase.promptPrefixFingerprint("Based on the following context...\nQuestion: X");
        assertEquals(16, fp.length(), "指纹为 SHA-256 前 16 位");
        assertEquals(fp, AskUseCase.promptPrefixFingerprint("Based on the following context...\nQuestion: X"));
        assertNotEquals(fp, AskUseCase.promptPrefixFingerprint("different prompt"));
    }

    @Test
    void fingerprintOnlyUsesPrefix() {
        String prefix = "A".repeat(512);
        String fp1 = AskUseCase.promptPrefixFingerprint(prefix + "TAIL-ONE");
        String fp2 = AskUseCase.promptPrefixFingerprint(prefix + "TAIL-TWO");
        assertEquals(fp1, fp2, "超过 512 字符的部分不参与指纹");
    }

    @Test
    void nullPromptYieldsEmptyFingerprint() {
        assertEquals("", AskUseCase.promptPrefixFingerprint(null));
    }

    @Test
    void cacheStatusFiveStatesAndLegacyHitCompatibility() {
        assertEquals("hit", CacheStatus.HIT.getCode());
        assertEquals("unreported", CacheStatus.UNREPORTED.getCode());
        assertTrue(CacheStatus.HIT.isHit(), "HIT 兼容旧 cache_hit=true");
        assertFalse(CacheStatus.MISS.isHit());
        assertFalse(CacheStatus.UNREPORTED.isHit());
        assertNull(CacheStatus.fromCodeOrNull("unknown"));
        assertEquals(CacheStatus.UNSUPPORTED, CacheStatus.fromCodeOrNull("unsupported"));
    }
}
