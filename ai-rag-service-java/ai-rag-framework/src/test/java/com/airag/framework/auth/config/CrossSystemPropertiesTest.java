package com.airag.framework.auth.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
