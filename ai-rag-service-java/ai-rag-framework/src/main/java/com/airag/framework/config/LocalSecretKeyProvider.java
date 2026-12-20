package com.airag.framework.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 本地密钥后端：密钥环 material 直接是 Base64 编码的 32 字节 AES 密钥。
 *
 * <p>这是默认后端，零外部依赖。为了兼容历史「明文口令」习惯，若 material 不是合法
 * Base64 或解码后长度不是 32 字节，则退化为对 UTF-8 字节做 SHA-256 派生，行为与旧
 * ApiKeyResolver 一致。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-17
 */
@Component
@ConditionalOnProperty(name = "rag.secrets.kms.type", havingValue = "local", matchIfMissing = true)
public class LocalSecretKeyProvider implements SecretKeyProvider {

    @Override
    public String type() {
        return "local";
    }

    @Override
    public byte[] resolve(String keyId, String material) {
        if (material == null || material.isBlank()) {
            throw new IllegalArgumentException("Empty key material for keyId=" + keyId);
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(material.trim());
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // 非 Base64 → 走下面的 SHA-256 派生
        }
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
