package com.airag.framework.auth.service;

import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.framework.auth.token.ServiceJwtVerifier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * N1：短效服务 Token 换取服务测试。
 */
class ServiceTokenExchangeServiceTest {

    private static final String SECRET = "exchange-test-secret";

    private CrossSystemProperties props(boolean enabled) {
        CrossSystemProperties p = new CrossSystemProperties();
        p.setServiceTokenExchangeEnabled(enabled);
        p.setServiceTokenTtlSeconds(120);
        p.setJwtSecret(SECRET);

        CrossSystemProperties.ExternalIdentity e = new CrossSystemProperties.ExternalIdentity();
        e.setExternalUserId("zhangsan");
        e.setInternalUserId(42L);
        e.setScopes("kb:1,kb:2");

        CrossSystemProperties.SystemConfig sys = new CrossSystemProperties.SystemConfig();
        sys.setSystemId("aiops");
        sys.setSystemName("智能运维");
        sys.setClientId("aiops-client");
        sys.setClientSecret("s3cr3t");
        sys.setExternalIdentities(List.of(e));
        p.setSystems(List.of(sys));
        return p;
    }

    @Test
    void 端点默认关闭时拒绝() {
        ServiceTokenExchangeService svc = new ServiceTokenExchangeService(props(false));
        ServiceTokenExchangeService.ExchangeException ex = assertThrows(
                ServiceTokenExchangeService.ExchangeException.class,
                () -> svc.exchange("aiops-client", "s3cr3t", "zhangsan"));
        assertEquals("403", ex.code);
    }

    @Test
    void 凭据错误拒绝() {
        ServiceTokenExchangeService svc = new ServiceTokenExchangeService(props(true));
        assertThrows(ServiceTokenExchangeService.ExchangeException.class,
                () -> svc.exchange("aiops-client", "wrong", "zhangsan"));
        assertThrows(ServiceTokenExchangeService.ExchangeException.class,
                () -> svc.exchange("unknown", "s3cr3t", "zhangsan"));
    }

    @Test
    void 外部身份未映射拒绝() {
        ServiceTokenExchangeService svc = new ServiceTokenExchangeService(props(true));
        ServiceTokenExchangeService.ExchangeException ex = assertThrows(
                ServiceTokenExchangeService.ExchangeException.class,
                () -> svc.exchange("aiops-client", "s3cr3t", "lisi"));
        assertEquals("403", ex.code);
    }

    @Test
    void 成功换取短效token且内部ID由平台权威解析() {
        ServiceTokenExchangeService svc = new ServiceTokenExchangeService(props(true));
        ServiceTokenExchangeService.ExchangeResult r =
                svc.exchange("aiops-client", "s3cr3t", "zhangsan");

        assertEquals("svc-short", r.tokenType());
        assertEquals(120L, r.expiresIn());
        assertEquals("aiops", r.systemId());
        assertEquals(42L, r.internalUserId());
        // 签出的 token 可被验签器消费，且内部 ID 是平台映射值，不是调用方自报
        ServiceJwtVerifier.VerificationResult v = ServiceJwtVerifier.verify(r.accessToken(), SECRET, 60);
        assertTrue(v.valid(), v.reason());
        assertEquals(42L, v.claimLong("internalUserId"));
        assertTrue(v.claimString("scopes").contains("kb:1"));
    }

    @Test
    void scope解析兼容空与逗号分隔() {
        assertTrue(ServiceTokenExchangeService.parseScopes(null).isEmpty());
        assertEquals(List.of("kb:1", "kb:2"),
                ServiceTokenExchangeService.parseScopes(" kb:1 , kb:2 "));
    }
}
