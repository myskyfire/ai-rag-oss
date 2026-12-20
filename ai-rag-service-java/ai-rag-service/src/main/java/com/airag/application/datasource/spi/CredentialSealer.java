package com.airag.application.datasource.spi;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.framework.config.SecretKeyRing;
import com.airag.framework.config.SecretKeyRingHolder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 凭据信封加密工具（数据源连接器共用）。
 *
 * <p>从 {@code DataSourceConfigCodec} 提取，供 Codec 与内置 ConnectorDescriptor 共用，
 * 保证"薄壳委托"改造前后密文格式完全一致（v2 信封按 keyId 轮换 / v1 单密钥兼容）。</p>
 *
 * <p>Java 只负责加密，解密在 Python Worker（datasource_crypto.py）按同样格式处理。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
public final class CredentialSealer {

    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private CredentialSealer() {
    }

    /** 把凭据 JSON 加密为 v1/v2 信封字符串。 */
    public static String seal(JSONObject payload) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            byte[] secretKey;
            String prefix;
            SecretKeyRing ring = SecretKeyRingHolder.get();
            if (ring != null && ring.isEnabled()) {
                secretKey = ring.getActiveKey();
                prefix = "v2." + ring.getActiveKeyId() + ".";
            } else {
                secretKey = key();
                prefix = "v1.";
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(secretKey, "AES"),
                new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
            return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Failed to encrypt credentials");
        }
    }

    private static byte[] key() {
        String value = System.getenv("RAG_DATASOURCE_CRYPTO_KEY");
        if (StrUtil.isBlank(value)) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "RAG_DATASOURCE_CRYPTO_KEY is not configured");
        }
        try {
            byte[] key = Base64.getDecoder().decode(value);
            if (key.length != 32) {
                throw new IllegalArgumentException();
            }
            return key;
        } catch (IllegalArgumentException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "RAG_DATASOURCE_CRYPTO_KEY must be a base64-encoded 32-byte key");
        }
    }
}
