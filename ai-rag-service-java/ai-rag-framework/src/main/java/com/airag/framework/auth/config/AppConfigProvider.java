package com.airag.framework.auth.config;

/**
 * 接入应用配置来源（依赖倒置接口）。
 *
 * <p>framework 模块不能依赖 dao 层，故把"跨系统配置从哪里来"抽象成接口：
 * 默认实现是 {@link CrossSystemProperties}（静态配置，存量回退）；数据库版由 service
 * 模块的 AppRegistryService 实现（DB 优先）。签发 / 验签链路只依赖本接口，不感知数据源。</p>
 *
 * <p>framework 侧用可选注入：没有 DB 实现时回退到 properties，保证存量行为与单测不受影响。</p>
 */
public interface AppConfigProvider {

    /** 按 clientId 查接入配置（换取短效 token 用）；未找到返回 null。 */
    CrossSystemProperties.SystemConfig findByClientId(String clientId);

    /** 按 systemId 查接入配置；未找到返回 null。 */
    CrossSystemProperties.SystemConfig findBySystemId(String systemId);

    /** systemId 是否为准入的应用（DB 或存量 properties）。 */
    boolean isAllowed(String systemId);

    /** 解析验签密钥：DB 应用走密钥管理引用，存量走 properties；未配置返回 null。 */
    String resolveJwtSecret(String systemId);
}
