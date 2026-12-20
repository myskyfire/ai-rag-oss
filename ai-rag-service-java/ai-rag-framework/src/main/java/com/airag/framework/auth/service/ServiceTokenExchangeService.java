package com.airag.framework.auth.service;

import com.airag.framework.auth.config.AppConfigProvider;
import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.framework.auth.token.ServiceTokenIssuer;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/**
 * N1：短效服务 Token 换取服务。
 *
 * <p>第三方系统用一个预先配置的 client 凭据（clientId/clientSecret）请求换取短效服务 token，
 * 平台侧根据 {@link CrossSystemProperties.SystemConfig#getExternalIdentities()} 映射
 * <b>权威解析</b> internalUserId 与 scopes——调用方不再自签 internalUserId，
 * 也拿不到长期签名密钥。签出的 token 用系统级验签密钥签名、短时效（默认 5 分钟），
 * 可被 {@code CrossSystemAuthInterceptor} 的既有 JWT 验签链路直接消费。</p>
 *
 * <p>端点默认关闭（{@code serviceTokenExchangeEnabled=false}），需显式开启并配好凭据，
 * 符合"默认关闭 + 灰度"纪律。不引入 OAuth 2.1 资源服务器。</p>
 */
@Service
public class ServiceTokenExchangeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServiceTokenExchangeService.class);

    private final CrossSystemProperties properties;
    /** 配置来源：默认回退 properties；生产由 Spring 注入 DB 优先的 AppRegistryService。 */
    private final AppConfigProvider configProvider;

    public ServiceTokenExchangeService(CrossSystemProperties properties) {
        this(properties, properties);
    }

    @Autowired
    public ServiceTokenExchangeService(CrossSystemProperties properties, AppConfigProvider configProvider) {
        this.properties = properties;
        this.configProvider = configProvider;
    }

    /** 换取结果。 */
    public record ExchangeResult(String accessToken, String tokenType, long expiresIn,
                                 String systemId, Long internalUserId) {
    }

    /** 换取被拒原因对应的领域异常，便于 controller 映射 HTTP 状态码。 */
    public static class ExchangeException extends RuntimeException {
        public final String code;

        public ExchangeException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * 用 client 凭据换取短效服务 token。
     *
     * @param clientId       系统 clientId
     * @param clientSecret   系统 clientSecret
     * @param externalUserId 被代人的外部用户 ID
     * @return 短效 token 结果
     * @throws ExchangeException 端点未启用 / 凭据错误 / 外部身份未映射
     */
    public ExchangeResult exchange(String clientId, String clientSecret, String externalUserId) {
        if (!properties.isServiceTokenExchangeEnabled()) {
            throw new ExchangeException("403", "service token exchange is disabled");
        }
        CrossSystemProperties.SystemConfig system = configProvider.findByClientId(clientId);
        if (system == null || !"active".equals(system.getStatus())
                || !matchesClientSecret(system, clientSecret)) {
            LOGGER.warn("【短效Token换取】client 凭据校验失败或应用已停用 | clientId={}", clientId);
            throw new ExchangeException("401", "invalid client credentials");
        }
        CrossSystemProperties.ExternalIdentity identity = system.findExternalIdentity(externalUserId);
        if (identity == null || identity.getInternalUserId() == null) {
            LOGGER.warn("【短效Token换取】外部身份未映射 | systemId={} | externalUserId={}",
                    system.getSystemId(), externalUserId);
            throw new ExchangeException("403", "external user is not mapped for this system");
        }
        String secret = configProvider.resolveJwtSecret(system.getSystemId());
        if (secret == null || secret.isBlank()) {
            LOGGER.error("【短效Token换取】未配置验签密钥，无法签发 | systemId={}", system.getSystemId());
            throw new ExchangeException("500", "jwt secret is not configured");
        }
        long ttl = properties.getServiceTokenTtlSeconds();
        if (ttl <= 0) {
            ttl = 300;
        }
        List<String> scopes = parseScopes(identity.getScopes());
        // P2：actor 双主体由平台侧 externalIdentities 配置权威声明，调用方无法传入，杜绝伪造数字员工身份。
        // P1：绑定系统级 apiKeyId，验签时据此校验 key 是否撤销/过期。
        String token = ServiceTokenIssuer.issue(
                system.getSystemId(), externalUserId, identity.getInternalUserId(), scopes,
                identity.getActorType(), identity.getActorId(), identity.getDelegationMode(),
                system.getApiKeyId(), ttl, secret);
        LOGGER.info("【短效Token换取】签发成功 | systemId={} | externalUserId={} | internalUserId={} "
                        + "| actor={} | keyId={} | ttl={}s",
                system.getSystemId(), externalUserId, identity.getInternalUserId(),
                identity.getActorType() == null ? "human/direct"
                        : identity.getActorType() + ":" + identity.getActorId(),
                system.getApiKeyId(), ttl);
        return new ExchangeResult(token, ServiceTokenIssuer.TOKEN_TYPE, ttl,
                system.getSystemId(), identity.getInternalUserId());
    }

    static List<String> parseScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * 校验 clientSecret：DB 应用存 SHA-256 哈希（先哈希再常量时间比对），
     * 存量 properties 存明文（直接常量时间比对）。
     */
    static boolean matchesClientSecret(CrossSystemProperties.SystemConfig system, String rawSecret) {
        if (system == null || rawSecret == null) {
            return false;
        }
        String expected = system.getClientSecret();
        if (expected == null) {
            return false;
        }
        if (system.isClientSecretHashed()) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                String rawHash = java.util.HexFormat.of()
                        .formatHex(digest.digest(rawSecret.getBytes(StandardCharsets.UTF_8)));
                return constantTimeEquals(expected, rawHash);
            } catch (Exception e) {
                return false;
            }
        }
        return constantTimeEquals(expected, rawSecret);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }
}
