package com.airag.framework.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

/**
 * API 密钥加解密与解析器。
 *
 * <p>存储策略（对齐主流 LLM 应用的密钥管理惯例）：
 * <ul>
 *   <li>用户在前端填写明文 API Key，落库前由 {@link #encrypt(String)} 用 AES-GCM 加密，
 *       密文以 {@code ENC:} 前缀标识后存入 {@code kb_model.api_key_ref}；</li>
 *   <li>配置 {@code RAG_SECRET_KEYRING} 后启用密钥轮换：新密文用
 *       {@code ENC:v2:{keyId}:{base64}} 信封，按 keyId 从密钥环取密钥；历史 {@code ENC:}
 *       密文仍用配置主密钥解密，老数据平滑兼容，详见 {@link SecretKeyRing}。</li>
 *   <li>查询接口一律不返回明文：{@code ModelVO.apiKeyRef} 加 {@code @JsonIgnore}，
 *       另以脱敏串 {@code apiKeyMasked} 告知前端"已配置"；</li>
 *   <li>编辑时留空表示不修改，只有填入新值才覆盖更新（只支持更换，不支持查看）。</li>
 * </ul>
 *
 * <p>解析策略（{@link #resolve(String)}，内部运行时统一入口，保持向后兼容）：
 * <ol>
 *   <li>值的格式：{@code ENC:} 开头 → 当作密文解密；</li>
 *   <li>非密文时先查 {@code rag.secrets.keys.{引用名}} 配置；</li>
 *   <li>再查环境变量 {@code RAG_SECRET_<REF>}；</li>
 *   <li>最后回退为值本身（兼容历史直接在字段存明文 key 的数据）。</li>
 * </ol>
 *
 * <p>加密主密钥通过 {@code rag.secrets.encryption-key} 配置（生产必须覆盖，
 * 支持环境变量 {@code RAG_SECRETS_ENCRYPTION_KEY}），默认仅用于本地开发。
 *
 * @author Copilot
 * @since 2026-07-27
 */
@Component
@ConfigurationProperties(prefix = "rag.secrets")
public class ApiKeyResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiKeyResolver.class);

    /** 密文前缀标识，用于区分加密值与历史明文/引用名 */
    public static final String CIPHER_PREFIX = "ENC:";

    /** v2 信封前缀：ENC:v2:{keyId}:{base64(iv+cipher)}，支持密钥轮换 */
    public static final String CIPHER_V2_PREFIX = "ENC:v2:";

    private static final String AES_ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;

    /** 配置注入的密钥映射：引用名 → 真实 key（兼容历史引用名机制） */
    private Map<String, String> keys = new HashMap<>();

    /**
     * AES 主密钥原文。默认值为本地开发密钥，生产必须通过配置/环境变量覆盖。
     * 实际 AES key 由该字符串经 SHA-256 派生，避免长度不合规。
     */
    private String encryptionKey = "ai-rag-local-dev-only-change-me-2026";

    private final SecureRandom secureRandom = new SecureRandom();

    public Map<String, String> getKeys() {
        return keys;
    }

    public void setKeys(Map<String, String> keys) {
        this.keys = keys;
    }

    public String getEncryptionKey() {
        return encryptionKey;
    }

    public void setEncryptionKey(String encryptionKey) {
        if (encryptionKey != null && !encryptionKey.isBlank()) {
            this.encryptionKey = encryptionKey;
        }
    }

    @PostConstruct
    public void logLoadedKeys() {
        LOGGER.info("ApiKeyResolver loaded {} key ref(s); encryption configured={}",
                keys.size(), encryptionKey != null && !encryptionKey.isBlank());
    }

    /**
     * 加密明文 API Key，返回带 {@code ENC:} 前缀的 Base64 密文。
     *
     * <p>幂等：已经是密文的值原样返回，避免重复加密。null/空白原样返回。
     *
     * @param plainKey 明文 key（来自前端填写）
     * @return 密文，或原样返回 null/空白
     */
    public String encrypt(String plainKey) {
        if (plainKey == null || plainKey.isBlank()) {
            return plainKey;
        }
        if (plainKey.startsWith(CIPHER_PREFIX)) {
            return plainKey;
        }
        SecretKeyRing ring = SecretKeyRingHolder.get();
        if (ring != null && ring.isEnabled()) {
            String keyId = ring.getActiveKeyId();
            java.security.Key activeKey = new javax.crypto.spec.SecretKeySpec(ring.getActiveKey(), "AES");
            return encryptWithKey(plainKey, activeKey, CIPHER_V2_PREFIX + keyId + ":");
        }
        // 未配置密钥环：保持历史行为（单密钥 ENC: 信封），零兼容风险
        try {
            return encryptWithKey(plainKey, buildKey(), CIPHER_PREFIX);
        } catch (Exception e) {
            LOGGER.error("Failed to encrypt API key: {}", e.getMessage());
            throw new IllegalStateException("API Key 加密失败", e);
        }
    }

    /**
     * 用指定密钥加密，返回 prefix + base64(iv+cipher)。
     */
    private String encryptWithKey(String plainKey, java.security.Key key, String prefix) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(AES_ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainKey.getBytes(StandardCharsets.UTF_8));

            byte[] payload = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(cipherText, 0, payload, iv.length, cipherText.length);
            return prefix + Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            LOGGER.error("Failed to encrypt API key: {}", e.getMessage());
            throw new IllegalStateException("API Key 加密失败", e);
        }
    }

    /**
     * 解析真实 API Key：优先解密密文，否则沿用历史引用名/明文兼容逻辑。
     *
     * @param storedValue 存储值（密文 / 引用名 / 明文）
     * @return 真实 API Key，无法解析时返回 null
     */
    public String resolve(String storedValue) {
        if (storedValue == null || storedValue.isBlank()) {
            return null;
        }

        // 0. 密文 → 直接解密
        if (storedValue.startsWith(CIPHER_PREFIX)) {
            return decrypt(storedValue);
        }

        // 1. 从配置注入的 keys map 查找
        String key = keys.get(storedValue);
        if (key != null && !key.isBlank()) {
            LOGGER.info("Resolved API key from config: ref={} keyPrefix={} keyLen={}",
                    storedValue, maskPrefix(key), key.length());
            return key;
        }

        // 2. 回退到环境变量 RAG_SECRET_<REF>
        String envName = "RAG_SECRET_" + storedValue.replace("-", "_").toUpperCase();
        key = System.getenv(envName);
        if (key != null && !key.isBlank()) {
            LOGGER.info("Resolved API key from env: ref={} env={} keyPrefix={} keyLen={}",
                    storedValue, envName, maskPrefix(key), key.length());
            return key;
        }

        // 3. 回退到值本身（兼容历史直接在字段存明文 key 的数据）
        LOGGER.info("No secret mapping found, using raw value as key: ref={} keyPrefix={} keyLen={}",
                storedValue, maskPrefix(storedValue), storedValue.length());
        return storedValue;
    }

    /**
     * 解密 {@code ENC:} 开头的密文。解密失败返回 null（不回退明文，避免泄露）。
     *
     * <p>公开给需要在 Java 侧读取凭据的场景（如团队 S3 存储后端的 AK/SK）。
     * 非密文输入原样返回，兼容历史明文数据。</p>
     */
    public String decrypt(String token) {
        if (token == null || token.isBlank()) {
            return token;
        }
        if (!token.startsWith(CIPHER_PREFIX)) {
            return token;
        }
        return decryptCipher(token);
    }

    /** 内部解密实现，仅处理密文信封。 */
    private String decryptCipher(String token) {
        try {
            java.security.Key key;
            String base64;
            if (token.startsWith(CIPHER_V2_PREFIX)) {
                // v2 信封：ENC:v2:{keyId}:{base64}，按 keyId 从密钥环取历史密钥
                int colon = token.indexOf(':', CIPHER_V2_PREFIX.length());
                if (colon < 0) {
                    LOGGER.warn("Malformed v2 encrypted API key: missing keyId separator");
                    return null;
                }
                String keyId = token.substring(CIPHER_V2_PREFIX.length(), colon);
                base64 = token.substring(colon + 1);
                SecretKeyRing ring = SecretKeyRingHolder.get();
                if (ring == null || !ring.keyIds().containsKey(keyId)) {
                    LOGGER.warn("Unknown keyId in encrypted API key: keyId={}", keyId);
                    return null;
                }
                key = new javax.crypto.spec.SecretKeySpec(ring.getKey(keyId), "AES");
            } else {
                // 历史 ENC: 信封：用配置的主密钥（保持旧数据可解）
                base64 = token.substring(CIPHER_PREFIX.length());
                key = buildKey();
            }
            byte[] payload = Base64.getDecoder().decode(base64);
            if (payload.length <= GCM_IV_BYTES) {
                LOGGER.warn("Malformed encrypted API key: too short");
                return null;
            }
            byte[] iv = Arrays.copyOfRange(payload, 0, GCM_IV_BYTES);
            byte[] cipherText = Arrays.copyOfRange(payload, GCM_IV_BYTES, payload.length);
            Cipher cipher = Cipher.getInstance(AES_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(cipherText);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("Failed to decrypt API key: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 生成脱敏展示串：保留前 6 位与后 4 位，中间以 **** 代替（至少保留首尾各 1 位）。
     */
    public String mask(String storedValue) {
        String real = resolve(storedValue);
        if (real == null || real.isBlank()) {
            return null;
        }
        int len = real.length();
        if (len <= 8) {
            return real.charAt(0) + "****" + real.charAt(len - 1);
        }
        return real.substring(0, 6) + "****" + real.substring(len - 4);
    }

    /**
     * 判断存储值是否已配置密钥（非 null、非空白）。
     */
    public boolean isConfigured(String storedValue) {
        return storedValue != null && !storedValue.isBlank();
    }

    /**
     * 检查指定引用名是否有对应的密钥配置（保留历史接口语义）。
     */
    public boolean hasKey(String apiKeyRef) {
        if (apiKeyRef == null || apiKeyRef.isBlank()) {
            return false;
        }
        if (apiKeyRef.startsWith(CIPHER_PREFIX)) {
            return decrypt(apiKeyRef) != null;
        }
        return keys.containsKey(apiKeyRef)
            || System.getenv("RAG_SECRET_" + apiKeyRef.replace("-", "_").toUpperCase()) != null;
    }

    private SecretKeySpec buildKey() throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(encryptionKey.getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(digest, "AES");
    }

    /**
     * 对 key 做脱敏处理，仅返回前 8 个字符用于日志比对。
     */
    static String maskPrefix(String key) {
        if (key == null) {
            return "null";
        }
        if (key.length() <= 8) {
            return key;
        }
        return key.substring(0, 8) + "...";
    }
}
