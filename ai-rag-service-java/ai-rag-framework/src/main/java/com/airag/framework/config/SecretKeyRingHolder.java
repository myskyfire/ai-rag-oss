package com.airag.framework.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 密钥环的 Spring 桥接与全局静态入口。
 *
 * <p>Spring 容器启动时按 {@code rag.secrets.kms.type} 选中的 {@link SecretKeyProvider}
 * 构建 {@link SecretKeyRing}，并注册为全局单例。这样静态工具类（如 DataSourceConfigCodec）
 * 和 Spring Bean（如 ApiKeyResolver）都能拿到同一个密钥环。</p>
 *
 * <p>未被 Spring 管理的场景（单元测试、main 方法）调用 {@link #get()} 时会懒加载一个
 * 基于环境变量的 local 密钥环，保证降级可用。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-17
 */
@Component
public class SecretKeyRingHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecretKeyRingHolder.class);

    private static volatile SecretKeyRing INSTANCE;

    private final ObjectProvider<SecretKeyProvider> providerProvider;

    public SecretKeyRingHolder(ObjectProvider<SecretKeyProvider> providerProvider) {
        this.providerProvider = providerProvider;
    }

    @PostConstruct
    public void init() {
        SecretKeyProvider provider = providerProvider.getIfAvailable(LocalSecretKeyProvider::new);
        INSTANCE = SecretKeyRing.fromEnv(provider);
        LOGGER.info("SecretKeyRing ready: enabled={}, activeKeyId={}, provider={}, keyIds={}",
                INSTANCE.isEnabled(),
                INSTANCE.getActiveKeyId(),
                provider.type(),
                INSTANCE.keyIds().keySet());
    }

    /** 全局静态入口：Spring 环境返回容器装配的实例，否则懒加载 local 实例。 */
    public static SecretKeyRing get() {
        SecretKeyRing ring = INSTANCE;
        if (ring == null) {
            synchronized (SecretKeyRingHolder.class) {
                ring = INSTANCE;
                if (ring == null) {
                    ring = SecretKeyRing.fromEnv(new LocalSecretKeyProvider());
                    INSTANCE = ring;
                }
            }
        }
        return ring;
    }

    /** 测试专用：注入自定义密钥环；传 null 恢复懒加载。 */
    public static void installForTest(SecretKeyRing ring) {
        INSTANCE = ring;
    }
}
