package com.airag.framework.auth.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跨系统准入配置测试。
 *
 * <p>旧的三段式简单 Token（sys:any:0 万能钥匙）兼容开关已彻底移除，仅保留
 * sk-rag- API Key / HS256 JWT 两类标准凭证；本测试锁定 MCP 强制鉴权等安全基线默认值。</p>
 */
@DisplayName("跨系统准入配置")
class CrossSystemPropertiesTest {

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
