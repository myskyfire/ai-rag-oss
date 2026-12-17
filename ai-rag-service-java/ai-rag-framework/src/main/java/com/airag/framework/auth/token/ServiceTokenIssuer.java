package com.airag.framework.auth.token;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 跨系统"短效服务 Token"签发器（零依赖 HS256，与 {@link ServiceJwtVerifier} 对称）。
 *
 * <p>N1：调用方不再自签长期 token，改为用系统凭据向平台换取短效服务 token。
 * 签发方在平台侧，内部用户 ID 由平台根据外部身份映射权威解析，调用方拿不到签名密钥，
 * 也拿不到长期 token。token 携带 {@code typ=svc-short} 与短时效 {@code exp}，
 * 可被 {@link ServiceJwtVerifier} 直接验证。</p>
 *
 * <p>不引入第三方 JWT 库，与验证器保持同一套扁平 JSON 约定：
 * scopes 序列化为逗号分隔字符串（验证器 applyScopes 用正则抽取 kb:(\d+)）。</p>
 */
public final class ServiceTokenIssuer {

    /** 短效 token 的 tokenType 声明，便于审计识别。 */
    public static final String TOKEN_TYPE = "svc-short";

    private ServiceTokenIssuer() {
    }

    /**
     * 签发 HS256 JWT。
     *
     * @param systemId       调用系统 ID
     * @param externalUserId 外部用户 ID（被代人的真实标识）
     * @param internalUserId 平台侧权威解析出的内部用户 ID
     * @param scopes         权限范围（可为 null）
     * @param ttlSeconds     有效期（秒），<=0 时抛异常
     * @param secret         HS256 密钥（平台侧，来自 resolveJwtSecret）
     * @return JWT 紧凑序列化字符串
     */
    public static String issue(String systemId, String externalUserId, Long internalUserId,
                               Iterable<String> scopes, long ttlSeconds, String secret) {
        return issue(systemId, externalUserId, internalUserId, scopes,
                null, null, null, ttlSeconds, secret);
    }

    /**
     * 签发带双主体（subject + actor）的 HS256 JWT。
     *
     * <p>{@code externalUserId} 是 subject（被服务对象），新增的 {@code actorType/actorId/delegationMode}
     * 描述真正执行调用的实体（真人/平台/数字员工）。对标 Entra Agent ID 的 {@code sub=用户, actor=agent}
     * 与 IBM Agent Identity 的 subject/actor 分离。三参数均可为 null——此时不写入 claim，
     * 验证侧缺省按 human/direct 处理，存量行为不变。</p>
     *
     * @param actorType       human | service | agent（可空）
     * @param actorId         执行者标识（可空；agent=agentId，service=systemId）
     * @param delegationMode  direct | delegated | autonomous（可空）
     */
    public static String issue(String systemId, String externalUserId, Long internalUserId,
                               Iterable<String> scopes,
                               String actorType, String actorId, String delegationMode,
                               long ttlSeconds, String secret) {
        return issue(systemId, externalUserId, internalUserId, scopes,
                actorType, actorId, delegationMode, null, ttlSeconds, secret);
    }

    /**
     * 签发带 keyId 的 HS256 JWT（P1 统一 key 生命周期）。
     *
     * <p>{@code keyId} 绑定平台侧一条 API Key 记录：验签时据此校验该 key 是否撤销/过期，
     * 实现"撤销一把 key 同时切断 API 推送与跨系统问答/MCP"。为空时不写入 claim，
     * 存量行为不变。</p>
     */
    public static String issue(String systemId, String externalUserId, Long internalUserId,
                               Iterable<String> scopes,
                               String actorType, String actorId, String delegationMode,
                               Long keyId, long ttlSeconds, String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("jwt secret is required to issue service token");
        }
        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("ttlSeconds must be positive");
        }
        if (systemId == null || externalUserId == null || internalUserId == null) {
            throw new IllegalArgumentException("systemId/externalUserId/internalUserId are required");
        }
        long now = System.currentTimeMillis() / 1000;

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "HS256");
        header.put("typ", "JWT");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("systemId", systemId);
        payload.put("externalUserId", externalUserId);
        payload.put("internalUserId", internalUserId);
        payload.put("tokenType", TOKEN_TYPE);
        // 双主体：仅当显式声明时才写入，缺省保持存量 token 形状
        if (actorType != null && !actorType.isBlank()) {
            payload.put("actorType", actorType);
        }
        if (actorId != null && !actorId.isBlank()) {
            payload.put("actorId", actorId);
        }
        if (delegationMode != null && !delegationMode.isBlank()) {
            payload.put("delegationMode", delegationMode);
        }
        if (keyId != null) {
            payload.put("keyId", keyId);
        }
        if (scopes != null) {
            StringBuilder sb = new StringBuilder();
            for (String s : scopes) {
                if (s == null || s.isBlank()) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(s);
            }
            payload.put("scopes", sb.toString());
        }
        payload.put("iat", now);
        payload.put("nbf", now);
        payload.put("exp", now + ttlSeconds);

        String h = base64Url(encodeJson(header).getBytes(StandardCharsets.UTF_8));
        String p = base64Url(encodeJson(payload).getBytes(StandardCharsets.UTF_8));
        String signingInput = h + "." + p;
        String signature = base64Url(hmacSha256(signingInput.getBytes(StandardCharsets.US_ASCII), secret));
        return signingInput + "." + signature;
    }

    /** 扁平 Map → JSON（仅字符串/数字/长整型，值做最小转义）。 */
    private static String encodeJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(escape(e.getKey())).append("\":");
            Object v = e.getValue();
            if (v instanceof Number || v instanceof Boolean) {
                sb.append(v);
            } else {
                sb.append('"').append(escape(String.valueOf(v))).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] hmacSha256(byte[] message, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(message);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 computation failed", e);
        }
    }
}
