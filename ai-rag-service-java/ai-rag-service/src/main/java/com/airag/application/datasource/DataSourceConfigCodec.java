package com.airag.application.datasource;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.enums.SourceType;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** 数据源配置规范化、凭据加密及安全输出。 */
final class DataSourceConfigCodec {

    private static final String CIPHER_FIELD = "credentialCipher";
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private DataSourceConfigCodec() {
    }

    static String createConfig(String sourceType, String configJson, String docId, String docUrl,
                               String appId, String appSecret) {
        JSONObject config = parse(configJson);
        if (SourceType.FEISHU.getCode().equals(sourceType)) {
            String token = firstNonBlank(docId, config.getStr("docId"));
            token = extractDocId(firstNonBlank(token, docUrl));
            if (StrUtil.isBlank(token)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu docId or Docx URL is required");
            }
            config.set("docId", token);
            if (StrUtil.isNotBlank(docUrl)) {
                config.set("docUrl", docUrl.trim());
            }
            encryptCredentials(config, appId, appSecret, true);
        } else if (SourceType.CONFLUENCE.getCode().equals(sourceType)) {
            String pageId = firstNonBlank(docId, config.getStr("pageId"));
            if (StrUtil.isBlank(pageId)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence pageId is required");
            }
            config.set("pageId", pageId.trim());
            encryptConfluenceToken(config);
        } else if (SourceType.URL_IMPORT.getCode().equals(sourceType)) {
            config.set("url", requireHttpUrl(firstNonBlank(docUrl, config.getStr("url"))));
        }
        return config.toString();
    }

    static String updateConfig(String sourceType, String existingConfigJson, String configJson,
                               String docId, String docUrl, String appId, String appSecret) {
        JSONObject config = parse(existingConfigJson);
        if (StrUtil.isNotBlank(configJson)) {
            config.putAll(parse(configJson));
        }
        if (SourceType.CONFLUENCE.getCode().equals(sourceType)) {
            String pageId = firstNonBlank(docId, config.getStr("pageId"));
            if (StrUtil.isBlank(pageId)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence pageId is required");
            }
            config.set("pageId", pageId.trim());
            encryptConfluenceToken(config);
            return config.toString();
        }
        if (SourceType.URL_IMPORT.getCode().equals(sourceType)) {
            config.set("url", requireHttpUrl(firstNonBlank(docUrl, config.getStr("url"))));
            return config.toString();
        }
        if (!SourceType.FEISHU.getCode().equals(sourceType)) {
            return config.toString();
        }
        String token = firstNonBlank(docId, config.getStr("docId"));
        token = extractDocId(firstNonBlank(token, docUrl));
        if (StrUtil.isBlank(token)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu docId or Docx URL is required");
        }
        config.set("docId", token);
        if (StrUtil.isNotBlank(docUrl)) {
            config.set("docUrl", docUrl.trim());
        }
        encryptCredentials(config, appId, appSecret, false);
        return config.toString();
    }

    static void validateSyncable(String sourceType, String configJson) {
        JSONObject config = parse(configJson);
        if (SourceType.FEISHU.getCode().equals(sourceType)) {
            if (StrUtil.isBlank(config.getStr("docId")) || StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu docId and credentials are required");
            }
            return;
        }
        if (SourceType.CONFLUENCE.getCode().equals(sourceType)) {
            if (StrUtil.isBlank(config.getStr("pageId")) || StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence pageId and token are required");
            }
            return;
        }
        if (SourceType.URL_IMPORT.getCode().equals(sourceType)) {
            requireHttpUrl(config.getStr("url"));
            return;
        }
        throw new BizException(ErrorCodes.UNPROCESSABLE,
            "Only feishu / confluence / url_import data sources are supported for sync");
    }

    static String toPublicConfig(String configJson) {
        JSONObject config = parse(configJson);
        boolean hasCredentials = config.containsKey(CIPHER_FIELD);
        config.remove(CIPHER_FIELD);
        config.remove("appSecret");
        config.remove("appId");
        config.remove("token");
        if (hasCredentials) {
            config.set("hasCredentials", true);
        }
        return config.toString();
    }

    /**
     * 构造发送给执行面的最小连接器配置；仅包含文档标识和供 Worker 内存解密的凭据密文。
     */
    static String toExecutionConfig(String configJson) {
        JSONObject config = parse(configJson);
        JSONObject result = JSONUtil.createObj();
        copyIfPresent(config, result, "docId");
        copyIfPresent(config, result, "docUrl");
        copyIfPresent(config, result, "pageId");
        copyIfPresent(config, result, "baseUrl");
        copyIfPresent(config, result, "url");
        copyIfPresent(config, result, CIPHER_FIELD);
        return result.toString();
    }

    private static void copyIfPresent(JSONObject source, JSONObject target, String field) {
        String value = source.getStr(field);
        if (StrUtil.isNotBlank(value)) {
            target.set(field, value);
        }
    }

    private static void encryptCredentials(JSONObject config, String appId, String appSecret, boolean required) {
        if (StrUtil.isBlank(appId) && StrUtil.isBlank(appSecret)) {
            if (required && StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu appId and appSecret are required");
            }
            return;
        }
        if (StrUtil.isBlank(appId) || StrUtil.isBlank(appSecret)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Feishu appId and appSecret must be provided together");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key(), "AES"),
                new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(JSONUtil.createObj().set("appId", appId.trim())
                .set("appSecret", appSecret).toString().getBytes(StandardCharsets.UTF_8));
            config.set(CIPHER_FIELD, "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted));
        } catch (Exception e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Failed to encrypt Feishu credentials");
        }
    }

    /** Confluence token 只以密文落库；更新时未重新提供则沿用已加密凭据。 */
    private static void encryptConfluenceToken(JSONObject config) {
        String token = firstNonBlank(config.getStr("token"), config.getStr("appSecret"));
        config.remove("token");
        config.remove("appSecret");
        if (StrUtil.isBlank(token)) {
            if (StrUtil.isBlank(config.getStr(CIPHER_FIELD))) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Confluence token is required");
            }
            return;
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key(), "AES"),
                new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(JSONUtil.createObj().set("token", token.trim())
                .toString().getBytes(StandardCharsets.UTF_8));
            config.set(CIPHER_FIELD, "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Failed to encrypt Confluence token");
        }
    }

    private static String requireHttpUrl(String value) {
        String url = StrUtil.isBlank(value) ? "" : value.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "url must be http/https");
        }
        return url;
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

    private static JSONObject parse(String value) {
        if (StrUtil.isBlank(value)) {
            return JSONUtil.createObj();
        }
        try {
            return JSONUtil.parseObj(value);
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "configJson must be a JSON object");
        }
    }

    private static String extractDocId(String value) {
        if (StrUtil.isBlank(value)) {
            return "";
        }
        String trimmed = value.trim();
        int marker = trimmed.indexOf("/docx/");
        if (marker >= 0) {
            String suffix = trimmed.substring(marker + 6);
            int end = suffix.indexOf('?');
            return (end >= 0 ? suffix.substring(0, end) : suffix).trim();
        }
        return trimmed.contains("://") ? "" : trimmed;
    }

    private static String firstNonBlank(String first, String second) {
        return StrUtil.isNotBlank(first) ? first.trim() : (second == null ? "" : second.trim());
    }
}
