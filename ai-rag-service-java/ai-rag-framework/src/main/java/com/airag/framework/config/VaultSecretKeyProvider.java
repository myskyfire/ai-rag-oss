package com.airag.framework.config;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * HashiCorp Vault KV v2 密钥后端。
 *
 * <p>仅在 {@code rag.secrets.kms.type=vault} 时装配。密钥环里的 material 视为相对
 * {@code path-prefix} 的 secret 路径，运行时通过 HTTP GET {@code /v1/{mount}/data/{path}}
 * 拉取，取 {@code data.data[field]} 作为密钥材料（Base64 32 字节或口令，复用本地解析）。
 * 拉取结果按 keyId 缓存，避免每次加解密都访问 Vault；密钥轮换时重启应用或刷新缓存即可。</p>
 *
 * <p>token 只作为请求头使用，绝不写入日志。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-17
 */
@Component
@ConfigurationProperties(prefix = "rag.secrets.kms.vault")
@ConditionalOnProperty(name = "rag.secrets.kms.type", havingValue = "vault")
public class VaultSecretKeyProvider implements SecretKeyProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(VaultSecretKeyProvider.class);

    private final LocalSecretKeyProvider localCodec = new LocalSecretKeyProvider();
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    /** Vault 地址，如 http://vault:8200 */
    private String address = "http://127.0.0.1:8200";
    /** Vault token，通过 VAULT_TOKEN 环境变量注入，禁止写死在配置库 */
    private String token = "";
    /** KV v2 mount 名 */
    private String mount = "secret";
    /** secret 路径前缀 */
    private String pathPrefix = "rag/secrets";
    /** data.data 中承载密钥的字段名 */
    private String field = "key";
    /** 连接/读取超时（毫秒） */
    private long timeoutMs = 3000;

    @Override
    public String type() {
        return "vault";
    }

    @Override
    public byte[] resolve(String keyId, String material) {
        if (material == null || material.isBlank()) {
            throw new IllegalArgumentException("Empty vault path for keyId=" + keyId);
        }
        byte[] cached = cache.get(keyId);
        if (cached != null) {
            return cached;
        }
        String path = mount + "/data/" + trimSlash(pathPrefix) + "/" + trimSlash(material);
        String url = trimSlash(address) + "/v1/" + path;
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(timeoutMs))
                    .build();
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json")
                    .GET();
            if (token != null && !token.isBlank()) {
                req.header("X-Vault-Token", token);
            }
            HttpResponse<String> resp = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Vault returned HTTP " + resp.statusCode()
                        + " for keyId=" + keyId + " path=" + path);
            }
            JSONObject body = JSONUtil.parseObj(resp.body());
            JSONObject data = body.getJSONObject("data");
            if (data == null) {
                throw new IllegalStateException("Vault response missing 'data' for keyId=" + keyId);
            }
            JSONObject payload = data.getJSONObject("data");
            if (payload == null) {
                throw new IllegalStateException("Vault response missing 'data.data' for keyId=" + keyId);
            }
            String secretMaterial = payload.getStr(field);
            if (secretMaterial == null || secretMaterial.isBlank()) {
                // 单字段 secret 时兼容取第一个值
                if (!payload.isEmpty()) {
                    String firstKey = payload.keySet().iterator().next();
                    secretMaterial = payload.getStr(firstKey);
                }
            }
            byte[] key = localCodec.resolve(keyId, secretMaterial);
            cache.put(keyId, key);
            LOGGER.info("Loaded encryption key from Vault: keyId={} path={}", keyId, path);
            return key;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading key from Vault: keyId=" + keyId, e);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load encryption key from Vault: keyId=" + keyId
                    + " path=" + path + " reason=" + e.getMessage(), e);
        }
    }

    /** 供运维/测试手动失效缓存，触发下一次重新拉取（密钥轮换热生效）。 */
    public void invalidateCache() {
        cache.clear();
    }

    private static String trimSlash(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("^/+|/+$", "");
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getMount() {
        return mount;
    }

    public void setMount(String mount) {
        this.mount = mount;
    }

    public String getPathPrefix() {
        return pathPrefix;
    }

    public void setPathPrefix(String pathPrefix) {
        this.pathPrefix = pathPrefix;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }
}
