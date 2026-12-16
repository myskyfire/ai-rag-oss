package com.airag.framework.auth.token;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ServiceJwtVerifier 单元测试：测试内构造 HS256 JWT 后验证各失败路径。
 */
class ServiceJwtVerifierTest {

    private static final String SECRET = "test-shared-secret";

    /** 按测试参数构造一个合法 HS256 JWT。 */
    private static String signJwt(String headerJson, String payloadJson, String secret) {
        try {
            String h = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            String p = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String s = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal((h + "." + p).getBytes(StandardCharsets.US_ASCII)));
            return h + "." + p + "." + s;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String validPayload() {
        long now = System.currentTimeMillis() / 1000;
        return "{\"systemId\":\"aiops\",\"externalUserId\":\"zhangsan\",\"internalUserId\":0,"
                + "\"iat\":" + now + ",\"exp\":" + (now + 600) + "}";
    }

    @Test
    void 合法JWT应通过并返回claims() {
        String token = signJwt("{\"alg\":\"HS256\"}", validPayload(), SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertTrue(result.valid());
        assertEquals("aiops", result.claimString("systemId"));
        assertEquals("zhangsan", result.claimString("externalUserId"));
        assertEquals(0L, result.claimLong("internalUserId"));
        assertNull(result.reason());
    }

    @Test
    void 篡改签名应拒绝() {
        String token = signJwt("{\"alg\":\"HS256\"}", validPayload(), SECRET);
        String tampered = token.substring(0, token.length() - 2) + "AA";

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(tampered, SECRET, 60);

        assertFalse(result.valid());
        assertEquals("signature mismatch", result.reason());
    }

    @Test
    void 密钥不符应拒绝() {
        String token = signJwt("{\"alg\":\"HS256\"}", validPayload(), SECRET);

        ServiceJwtVerifier.VerificationResult result =
                ServiceJwtVerifier.verify(token, "wrong-secret", 60);

        assertFalse(result.valid());
        assertEquals("signature mismatch", result.reason());
    }

    @Test
    void 过期Token应拒绝() {
        long now = System.currentTimeMillis() / 1000;
        String payload = "{\"systemId\":\"aiops\",\"exp\":" + (now - 1000) + "}";
        String token = signJwt("{\"alg\":\"HS256\"}", payload, SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertFalse(result.valid());
        assertEquals("token expired", result.reason());
    }

    @Test
    void 缺失exp应拒绝() {
        String token = signJwt("{\"alg\":\"HS256\"}", "{\"systemId\":\"aiops\"}", SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertFalse(result.valid());
        assertEquals("exp claim is required", result.reason());
    }

    @Test
    void nbf未到应拒绝() {
        long now = System.currentTimeMillis() / 1000;
        String payload = "{\"exp\":" + (now + 600) + ",\"nbf\":" + (now + 300) + "}";
        String token = signJwt("{\"alg\":\"HS256\"}", payload, SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 0);

        assertFalse(result.valid());
        assertEquals("token not yet valid", result.reason());
    }

    @Test
    void 算法混淆应拒绝() {
        String token = signJwt("{\"alg\":\"RS256\"}", validPayload(), SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertFalse(result.valid());
        assertTrue(result.reason().startsWith("unsupported alg"));
    }

    @Test
    void none算法应拒绝() {
        String token = signJwt("{\"alg\":\"none\"}", validPayload(), SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertFalse(result.valid());
    }

    @Test
    void 未配置密钥应拒绝() {
        String token = signJwt("{\"alg\":\"HS256\"}", validPayload(), SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, null, 60);

        assertFalse(result.valid());
        assertEquals("jwt secret is not configured", result.reason());
    }

    @Test
    void 格式判断应识别JWT() {
        assertTrue(ServiceJwtVerifier.looksLikeJwt("a.b.c"));
        assertFalse(ServiceJwtVerifier.looksLikeJwt("a:b:c"));
        assertFalse(ServiceJwtVerifier.looksLikeJwt("abc"));
        assertFalse(ServiceJwtVerifier.looksLikeJwt(null));
    }

    @Test
    void 时钟偏差内的小幅偏差应容忍() {
        long now = System.currentTimeMillis() / 1000;
        // 过期 30 秒，但容忍 60 秒 → 应通过
        String payload = "{\"systemId\":\"aiops\",\"exp\":" + (now - 30) + "}";
        String token = signJwt("{\"alg\":\"HS256\"}", payload, SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertTrue(result.valid());
        assertNotNull(result.claimString("systemId"));
    }

    @Test
    void 字符串形式的数字声明应可读取() {
        long now = System.currentTimeMillis() / 1000;
        String payload = "{\"internalUserId\":\"42\",\"exp\":" + (now + 600) + "}";
        String token = signJwt("{\"alg\":\"HS256\"}", payload, SECRET);

        ServiceJwtVerifier.VerificationResult result = ServiceJwtVerifier.verify(token, SECRET, 60);

        assertTrue(result.valid());
        assertEquals(42L, result.claimLong("internalUserId"));
    }
}
