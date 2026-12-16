package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ApiKeyEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * N7：API Key 过期与 scope 语义单测（纯函数，无需 DB）。
 */
class ApiKeyExpiryScopeTest {

    private ApiKeyEntity key(LocalDateTime expiresAt, String scopes) {
        ApiKeyEntity e = new ApiKeyEntity();
        e.setExpiresAt(expiresAt);
        e.setScopes(scopes);
        return e;
    }

    @Test
    void 无过期时间的历史key不判过期() {
        ApiKeyEntity legacy = key(null, null);
        assertFalse(ApiKeyRepository.isExpired(legacy, LocalDateTime.now()));
    }

    @Test
    void 未到期的key不判过期() {
        ApiKeyEntity k = key(LocalDateTime.now().plusDays(1), "api:push");
        assertFalse(ApiKeyRepository.isExpired(k, LocalDateTime.now()));
    }

    @Test
    void 已过期和恰好到点的key判过期() {
        LocalDateTime now = LocalDateTime.now();
        assertTrue(ApiKeyRepository.isExpired(key(now.minusSeconds(1), "api:push"), now));
        assertTrue(ApiKeyRepository.isExpired(key(now, "api:push"), now), "到点即过期");
    }

    @Test
    void 历史key空scope全权限放行() {
        assertTrue(ApiKeyRepository.hasScope(key(null, null), "api:push"));
        assertTrue(ApiKeyRepository.hasScope(key(null, "  "), "anything"));
    }

    @Test
    void scope精确匹配与逗号分隔() {
        assertTrue(ApiKeyRepository.hasScope(key(null, "api:push,api:read"), "api:push"));
        assertTrue(ApiKeyRepository.hasScope(key(null, " api:read , api:push "), "api:push"));
        assertFalse(ApiKeyRepository.hasScope(key(null, "api:read"), "api:push"));
    }

    @Test
    void scope通配与空入参() {
        assertTrue(ApiKeyRepository.hasScope(key(null, "*"), "api:push"));
        assertFalse(ApiKeyRepository.hasScope(null, "api:push"));
        assertFalse(ApiKeyRepository.hasScope(key(null, "api:push"), null));
        assertFalse(ApiKeyRepository.hasScope(key(null, "api:push"), "  "));
    }
}
