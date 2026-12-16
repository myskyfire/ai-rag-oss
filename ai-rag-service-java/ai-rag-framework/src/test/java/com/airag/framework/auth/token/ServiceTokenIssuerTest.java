package com.airag.framework.auth.token;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * N1：短效服务 Token 签发器测试——签发后必须能被既有验签器直接消费。
 */
class ServiceTokenIssuerTest {

    private static final String SECRET = "platform-signing-secret";

    @Test
    void 签发的token可被验签器验证且声明完整() {
        String token = ServiceTokenIssuer.issue("aiops", "zhangsan", 42L,
                List.of("kb:1", "kb:2"), 300, SECRET);

        assertTrue(ServiceJwtVerifier.looksLikeJwt(token));
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid(), r.reason());
        assertEquals("aiops", r.claimString("systemId"));
        assertEquals("zhangsan", r.claimString("externalUserId"));
        assertEquals(42L, r.claimLong("internalUserId"));
        assertEquals("svc-short", r.claimString("tokenType"));
        String scopes = r.claimString("scopes");
        assertTrue(scopes.contains("kb:1") && scopes.contains("kb:2"));
        long exp = r.claimLong("exp");
        long iat = r.claimLong("iat");
        assertEquals(300L, exp - iat, "有效期应为 ttl 秒");
    }

    @Test
    void 篡改签名后验签失败() {
        String token = ServiceTokenIssuer.issue("aiops", "u", 0L, null, 300, SECRET);
        String tampered = token.substring(0, token.length() - 2) + "AA";
        assertFalse(ServiceJwtVerifier.verify(tampered, SECRET, 60).valid());
    }

    @Test
    void 非正ttl拒绝签发() {
        assertThrows(IllegalArgumentException.class,
                () -> ServiceTokenIssuer.issue("aiops", "u", 0L, null, 0, SECRET));
        assertThrows(IllegalArgumentException.class,
                () -> ServiceTokenIssuer.issue("aiops", "u", 0L, null, -10, SECRET));
    }

    @Test
    void 缺少密钥或身份参数拒绝签发() {
        assertThrows(IllegalArgumentException.class,
                () -> ServiceTokenIssuer.issue("aiops", "u", 0L, null, 300, null));
        assertThrows(IllegalArgumentException.class,
                () -> ServiceTokenIssuer.issue("aiops", "u", null, null, 300, SECRET));
    }

    @Test
    void scopes为null时不产生scopes声明() {
        String token = ServiceTokenIssuer.issue("aiops", "u", 0L, null, 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid());
        assertNull(r.claimString("scopes"));
    }
}
