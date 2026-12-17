package com.airag.framework.auth.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跨系统准入配置测试。
 *
 * <p>锁定 N5 安全止血契约：简单三段 Token 默认关闭，消除"白名单内系统
 * 用 sys:any:0 直接拿到 admin(0) 管理员视线"的万能钥匙；显式开启仍可用。</p>
 */
@DisplayName("跨系统准入配置")
class CrossSystemPropertiesTest {

    @Test
    @DisplayName("简单 Token 默认关闭（万能钥匙止血）")
    void legacySimpleTokenDisabledByDefault() {
        CrossSystemProperties properties = new CrossSystemProperties();
        assertFalse(properties.isLegacySimpleTokenEnabled(),
                "简单三段 Token 必须默认关闭，避免无需验签即可冒充 admin(0)");
    }

    @Test
    @DisplayName("显式开启简单 Token 仍兼容存量调用方")
    void legacySimpleTokenCanBeExplicitlyEnabled() {
        CrossSystemProperties properties = new CrossSystemProperties();
        properties.setLegacySimpleTokenEnabled(true);
        assertTrue(properties.isLegacySimpleTokenEnabled());
    }

    @Test
    @DisplayName("P0: MCP 强制鉴权默认开启（fail-closed 安全基线）")
    void mcpAuthRequiredByDefault() {
        CrossSystemProperties properties = new CrossSystemProperties();
        assertTrue(properties.isMcpAuthRequired(),
                "MCP 端点必须默认 fail-closed，无身份直接 401");
    }

    @Test
    @DisplayName("P0: MCP 强制鉴权可显式关闭用于灰度回退")
    void mcpAuthCanBeDisabledExplicitly() {
        CrossSystemProperties properties = new CrossSystemProperties();
        properties.setMcpAuthRequired(false);
        assertFalse(properties.isMcpAuthRequired());
    }

    @Test
    @DisplayName("P1/P2: 系统可绑定 apiKeyId 并对外部用户权威声明 actor")
    void systemConfigSupportsKeyBindingAndActorDeclaration() {
        CrossSystemProperties props = new CrossSystemProperties();
        CrossSystemProperties.SystemConfig sys = new CrossSystemProperties.SystemConfig();
        sys.setSystemId("aiops");
        sys.setApiKeyId(88L);
        CrossSystemProperties.ExternalIdentity id = new CrossSystemProperties.ExternalIdentity();
        id.setExternalUserId("zhangsan");
        id.setInternalUserId(42L);
        id.setActorType("agent");
        id.setActorId("agent-cs-01");
        id.setDelegationMode("delegated");
        sys.getExternalIdentities().add(id);
        props.getSystems().add(sys);

        assertTrue(props.isAllowed("aiops"));
        assertEquals(88L, props.getSystems().get(0).getApiKeyId(), "apiKeyId 应可配置读取");
        CrossSystemProperties.ExternalIdentity resolved = sys.findExternalIdentity("zhangsan");
        assertNotNull(resolved);
        assertEquals("agent", resolved.getActorType());
        assertEquals("agent-cs-01", resolved.getActorId());
        assertEquals("delegated", resolved.getDelegationMode());
    }
}
