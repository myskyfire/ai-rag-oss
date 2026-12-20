package com.airag.framework.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 密钥轮换测试：覆盖 legacy 单密钥兼容、v2 信封轮换、历史密钥解密、未知 keyId 拒绝。
 */
class SecretKeyRotationTest {

    private static String b64Key(String seed) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void tearDown() {
        SecretKeyRingHolder.installForTest(null);
    }

    private SecretKeyRing ring(String json) {
        return new SecretKeyRing(new LocalSecretKeyProvider(), json);
    }

    @Test
    void legacyEncryptionWorksWithoutKeyRing() {
        SecretKeyRingHolder.installForTest(ring(null)); // 未启用密钥环
        ApiKeyResolver resolver = new ApiKeyResolver();
        resolver.setEncryptionKey("legacy-master-key");

        String sealed = resolver.encrypt("sk-legacy-secret");
        assertTrue(sealed.startsWith(ApiKeyResolver.CIPHER_PREFIX));
        assertFalse(sealed.startsWith(ApiKeyResolver.CIPHER_V2_PREFIX));
        assertEquals("sk-legacy-secret", resolver.resolve(sealed));
    }

    @Test
    void v2EnvelopeUsesActiveKeyAndDecryptsById() {
        String k1 = b64Key("key-2025q4");
        SecretKeyRingHolder.installForTest(ring(
                "{\"active\":\"k2025q4\",\"keys\":{\"k2025q4\":\"" + k1 + "\"}}"));
        ApiKeyResolver resolver = new ApiKeyResolver();

        String sealed = resolver.encrypt("sk-rotate-me");
        assertTrue(sealed.startsWith(ApiKeyResolver.CIPHER_V2_PREFIX));
        assertTrue(sealed.contains(":k2025q4:"));
        assertEquals("sk-rotate-me", resolver.resolve(sealed));
    }

    @Test
    void historicalCiphertextStillDecryptsAfterRotation() {
        String kOld = b64Key("key-old");
        String kNew = b64Key("key-new");

        // 轮换前：用旧 active key 加密
        SecretKeyRingHolder.installForTest(ring(
                "{\"active\":\"kOld\",\"keys\":{\"kOld\":\"" + kOld + "\"}}"));
        ApiKeyResolver before = new ApiKeyResolver();
        String oldSealed = before.encrypt("sk-history");

        // 轮换后：active 切到新 key，旧 key 仍在环中
        SecretKeyRingHolder.installForTest(ring(
                "{\"active\":\"kNew\",\"keys\":{\"kOld\":\"" + kOld + "\",\"kNew\":\"" + kNew + "\"}}"));
        ApiKeyResolver after = new ApiKeyResolver();
        String newSealed = after.encrypt("sk-fresh");

        assertTrue(newSealed.contains(":kNew:"));
        // 历史密文用旧 keyId 依然可解
        assertEquals("sk-history", after.resolve(oldSealed));
        assertEquals("sk-fresh", after.resolve(newSealed));
        assertNotEquals(oldSealed.substring(0, 20), newSealed.substring(0, 20));
    }

    @Test
    void legacyCiphertextDecryptsEvenWhenRingEnabled() {
        // 老数据在密钥环启用后仍要走配置主密钥解密
        SecretKeyRingHolder.installForTest(ring(null));
        ApiKeyResolver legacyResolver = new ApiKeyResolver();
        legacyResolver.setEncryptionKey("legacy-master-key");
        String oldSealed = legacyResolver.encrypt("sk-legacy-data");

        SecretKeyRingHolder.installForTest(ring(
                "{\"active\":\"kNew\",\"keys\":{\"kNew\":\"" + b64Key("key-new") + "\"}}"));
        ApiKeyResolver newResolver = new ApiKeyResolver();
        newResolver.setEncryptionKey("legacy-master-key");
        assertEquals("sk-legacy-data", newResolver.resolve(oldSealed));
    }

    @Test
    void unknownKeyIdIsRejected() {
        SecretKeyRingHolder.installForTest(ring(
                "{\"active\":\"kNew\",\"keys\":{\"kNew\":\"" + b64Key("key-new") + "\"}}"));
        ApiKeyResolver resolver = new ApiKeyResolver();
        String forged = ApiKeyResolver.CIPHER_V2_PREFIX + "kUnknown:" + Base64.getEncoder()
                .encodeToString(new byte[24]);
        assertNull(resolver.resolve(forged));
    }

    @Test
    void ringDisabledWhenActiveMissing() {
        SecretKeyRing disabled = ring("{\"active\":\"kMissing\",\"keys\":{\"k1\":\"" + b64Key("k1") + "\"}}");
        assertFalse(disabled.isEnabled());
        SecretKeyRing enabled = ring("{\"active\":\"k1\",\"keys\":{\"k1\":\"" + b64Key("k1") + "\"}}");
        assertTrue(enabled.isEnabled());
        assertEquals("k1", enabled.getActiveKeyId());
    }
}
