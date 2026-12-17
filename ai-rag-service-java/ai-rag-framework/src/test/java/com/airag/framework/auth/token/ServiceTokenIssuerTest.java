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

    @Test
    void 存量token不含actor声明保持向后兼容() {
        String token = ServiceTokenIssuer.issue("aiops", "zhangsan", 42L,
                List.of("kb:1"), 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid());
        assertNull(r.claimString("actorType"), "旧签名不应写入 actorType");
        assertNull(r.claimString("actorId"), "旧签名不应写入 actorId");
        assertNull(r.claimString("delegationMode"), "旧签名不应写入 delegationMode");
    }

    @Test
    void 双主体token签发后actor声明可被验签器读取() {
        String token = ServiceTokenIssuer.issue("cs-platform", "zhangsan", 42L,
                List.of("kb:1"), "agent", "agent-cs-01", "delegated", 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid(), r.reason());
        assertEquals("cs-platform", r.claimString("systemId"));
        assertEquals("zhangsan", r.claimString("externalUserId"), "subject 仍是被服务的人");
        assertEquals("agent", r.claimString("actorType"), "actor 是执行者类型");
        assertEquals("agent-cs-01", r.claimString("actorId"), "actor 是数字员工标识");
        assertEquals("delegated", r.claimString("delegationMode"));
    }

    @Test
    void 自主模式数字员工token可签发() {
        String token = ServiceTokenIssuer.issue("scheduler", "agent-report-bot", 7L,
                null, "agent", "agent-report-bot", "autonomous", 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid());
        assertEquals("autonomous", r.claimString("delegationMode"));
        assertEquals("agent-report-bot", r.claimString("actorId"));
    }

    @Test
    void P1_keyId声明可签发并验签() {
        String token = ServiceTokenIssuer.issue("aiops", "zhangsan", 42L,
                List.of("kb:1"), "agent", "agent-a", "delegated", 88L, 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid(), r.reason());
        assertEquals(88L, r.claimLong("keyId"), "绑定的 API Key ID 应写入 claim");
        assertEquals("agent", r.claimString("actorType"));
    }

    @Test
    void P1_keyId为null时不产生声明保持存量兼容() {
        String token = ServiceTokenIssuer.issue("aiops", "zhangsan", 42L,
                List.of("kb:1"), "agent", "agent-a", "delegated", null, 300, SECRET);
        ServiceJwtVerifier.VerificationResult r = ServiceJwtVerifier.verify(token, SECRET, 60);
        assertTrue(r.valid());
        assertNull(r.claimLong("keyId"), "存量 token 不应带 keyId");
    }
}
