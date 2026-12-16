package com.airag.framework.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 跨系统服务 Token 的 HS256 JWT 验证器（零依赖实现）。
 *
 * <p>仅实现跨系统内部调用所需的 JWS 紧凑序列化（HS256）验证：
 * {@code base64url(header).base64url(payload).base64url(signature)}。
 * 不支持其他算法；alg 不为 HS256 时一律拒绝，防止算法混淆攻击。</p>
 *
 * <p>声明校验：{@code exp}（必填，含时钟偏差容忍）、{@code nbf}（可选）、
 * {@code iat}（可选）。签名比对使用常量时间比较。</p>
 */
public final class ServiceJwtVerifier {

    private ServiceJwtVerifier() {
    }

    /**
     * 验证结果。
     */
    public record VerificationResult(boolean valid, Map<String, Object> claims, String reason) {
        public static VerificationResult ok(Map<String, Object> claims) {
            return new VerificationResult(true, claims, null);
        }

        public static VerificationResult fail(String reason) {
            return new VerificationResult(false, Collections.emptyMap(), reason);
        }

        public String claimString(String name) {
            Object value = claims.get(name);
            return value instanceof String s ? s : null;
        }

        public Long claimLong(String name) {
            Object value = claims.get(name);
            if (value instanceof Number n) {
                return n.longValue();
            }
            if (value instanceof String s) {
                try {
                    return Long.parseLong(s);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }
    }

    /**
     * 判断 token 是否为 JWT 紧凑序列化格式（含两个点号）。
     */
    public static boolean looksLikeJwt(String token) {
        return token != null && token.chars().filter(c -> c == '.').count() == 2;
    }

    /**
     * 验证 HS256 JWT 并返回 claims。
     *
     * @param token            JWT 紧凑序列化字符串
     * @param secret           HS256 密钥
     * @param clockSkewSeconds 时钟偏差容忍（秒）
     */
    public static VerificationResult verify(String token, String secret, long clockSkewSeconds) {
        if (token == null || token.isBlank()) {
            return VerificationResult.fail("token is blank");
        }
        if (secret == null || secret.isBlank()) {
            return VerificationResult.fail("jwt secret is not configured");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return VerificationResult.fail("malformed jwt structure");
        }

        // 1. 校验 header：仅允许 HS256
        Map<String, Object> header;
        try {
            header = decodeJsonSegment(parts[0]);
        } catch (Exception e) {
            return VerificationResult.fail("invalid header encoding");
        }
        if (!"HS256".equals(header.get("alg"))) {
            return VerificationResult.fail("unsupported alg: " + header.get("alg"));
        }

        // 2. 验签（常量时间比较）
        byte[] expected = hmacSha256((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII), secret);
        byte[] actual;
        try {
            actual = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return VerificationResult.fail("invalid signature encoding");
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            return VerificationResult.fail("signature mismatch");
        }

        // 3. 解析 payload
        Map<String, Object> claims;
        try {
            claims = decodeJsonSegment(parts[1]);
        } catch (Exception e) {
            return VerificationResult.fail("invalid payload encoding");
        }

        // 4. 时效校验
        long now = System.currentTimeMillis() / 1000;
        Long exp = claimEpoch(claims.get("exp"));
        if (exp == null) {
            return VerificationResult.fail("exp claim is required");
        }
        if (now - clockSkewSeconds > exp) {
            return VerificationResult.fail("token expired");
        }
        Long nbf = claimEpoch(claims.get("nbf"));
        if (nbf != null && now + clockSkewSeconds < nbf) {
            return VerificationResult.fail("token not yet valid");
        }
        Long iat = claimEpoch(claims.get("iat"));
        if (iat != null && now + clockSkewSeconds < iat) {
            return VerificationResult.fail("token issued in the future");
        }

        return VerificationResult.ok(claims);
    }

    private static Long claimEpoch(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Map<String, Object> decodeJsonSegment(String base64Url) {
        // 最小化 JSON 解析：仅支持扁平 key-value 对象（数字/字符串/布尔），
        // 复杂嵌套声明对跨系统 Token 场景无必要
        byte[] decoded = Base64.getUrlDecoder().decode(base64Url);
        String json = new String(decoded, StandardCharsets.UTF_8).trim();
        if (!json.startsWith("{") || !json.endsWith("}")) {
            throw new IllegalArgumentException("not a json object");
        }
        Map<String, Object> result = new HashMap<>();
        String body = json.substring(1, json.length() - 1);
        for (String entry : splitTopLevel(body)) {
            int colon = entry.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = unquote(entry.substring(0, colon).trim());
            String rawValue = entry.substring(colon + 1).trim();
            result.put(key, parseValue(rawValue));
        }
        return result;
    }

    private static java.util.List<String> splitTopLevel(String body) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inString = false;
        int depth = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '"' && (i == 0 || body.charAt(i - 1) != '\\')) {
                inString = !inString;
            }
            if (!inString) {
                if (c == '{' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ']') {
                    depth--;
                } else if (c == ',' && depth == 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                    continue;
                }
            }
            current.append(c);
        }
        if (!current.toString().isBlank()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private static String unquote(String value) {
        String trimmed = value.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static Object parseValue(String raw) {
        if (raw.startsWith("\"")) {
            return unquote(raw);
        }
        if ("true".equals(raw) || "false".equals(raw)) {
            return Boolean.parseBoolean(raw);
        }
        try {
            if (raw.contains(".")) {
                return Double.parseDouble(raw);
            }
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return raw;
        }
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
