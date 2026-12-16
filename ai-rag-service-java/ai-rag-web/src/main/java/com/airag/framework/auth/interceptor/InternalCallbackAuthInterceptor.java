package com.airag.framework.auth.interceptor;

import tools.jackson.databind.ObjectMapper;
import com.airag.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 内部回调服务间签名和一次性 nonce 校验拦截器。
 *
 * <p>仅接受 v2 token：{@code sysId|timestamp|nonce|HMAC_SHA256(secret,
 * sysId + "|" + timestamp + "|" + nonce + "|" + callbackId)}。v1 的 MD5 三段 token 被明确拒绝，
 * 防止在过渡期保留可重放的弱协议。nonce 通过 Redis {@code SET NX EX} 原子占用；
 * Redis 不可用时 fail closed，绝不进入任务状态更新。</p>
 */
@Component
public class InternalCallbackAuthInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalCallbackAuthInterceptor.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final long MAX_TIMESTAMP_SKEW_MS = 5 * 60 * 1000L;
    private static final Duration NONCE_TTL = Duration.ofMillis(MAX_TIMESTAMP_SKEW_MS * 2);
    private static final String SYS_ID_HEADER = "sysid";
    private static final String SIGN_HEADER = "sign-server-auth";
    public static final String CALLBACK_ID_ATTRIBUTE = InternalCallbackAuthInterceptor.class.getName() + ".callbackId";
    public static final String CALLBACK_SYS_ID_ATTRIBUTE = InternalCallbackAuthInterceptor.class.getName() + ".sysId";
    private static final String CALLBACK_ID_HEADER = "x-callback-id";
    private static final String NONCE_KEY_PREFIX = "rag:internal-callback:nonce:";

    private final String sysId;
    private final String accessKeySecret;
    private final StringRedisTemplate redisTemplate;

    /**
     * Spring 运行时唯一使用的构造器。
     *
     * <p>拦截器现在依赖配置项与 Redis 防重放能力；显式标注为注入构造器，
     * 避免 Spring 在存在测试辅助入口时退回到默认构造器解析路径，导致生产
     * 环境启动时报 "No default constructor found"。</p>
     */
    @Autowired
    public InternalCallbackAuthInterceptor(
            @Value("${rag.auth.cross-system.sys-id:}") String sysId,
            @Value("${rag.auth.cross-system.access-key-secret:}") String accessKeySecret,
            StringRedisTemplate redisTemplate) {
        this.sysId = sysId;
        this.accessKeySecret = accessKeySecret;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 供非 Spring 单元测试直接构造拦截器。
     *
     * <p>测试可以按需传入 mock Redis；生产代码必须走上面的 Spring 注入构造器，
     * 这样 bean 装配时只有一条明确的候选路径。</p>
     */
    static InternalCallbackAuthInterceptor forTest(String sysId, String accessKeySecret) {
        return new InternalCallbackAuthInterceptor(sysId, accessKeySecret, null);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String headerSysId = request.getHeader(SYS_ID_HEADER);
        String sign = request.getHeader(SIGN_HEADER);
        if (isBlank(sysId) || isBlank(accessKeySecret)) {
            LOGGER.error("【回调鉴权】服务端未配置签名凭据 | configuredSysId={} | hasSecret={}",
                    sysId, !isBlank(accessKeySecret));
            return reject(response, "服务间签名未配置，拒绝回调");
        }
        if (isBlank(headerSysId) || isBlank(sign)) {
            LOGGER.warn("【回调鉴权】请求缺少签名头 | hasSysId={} | hasSign={} | uri={}",
                    !isBlank(headerSysId), !isBlank(sign), request.getRequestURI());
            return reject(response, "缺少服务间签名");
        }

        String callbackId = request.getHeader(CALLBACK_ID_HEADER);
        if (isBlank(callbackId) || callbackId.length() < 16 || callbackId.length() > 128) {
            LOGGER.warn("【回调鉴权】callbackId 头非法 | callbackId={} | length={}",
                    callbackId, callbackId == null ? 0 : callbackId.length());
            return reject(response, "缺少或非法 callbackId");
        }
        String nonce = verifySignature(headerSysId, sign, callbackId);
        if (nonce == null) {
            return reject(response, "服务间签名校验失败");
        }
        if (!reserveNonce(headerSysId, nonce)) {
            return reject(response, "回调 nonce 已使用或 Redis 不可用");
        }
        request.setAttribute(CALLBACK_ID_ATTRIBUTE, callbackId);
        request.setAttribute(CALLBACK_SYS_ID_ATTRIBUTE, headerSysId);
        return true;
    }

    /** @return 已验签 nonce；格式、时钟或签名不合法则返回 null。 */
    private String verifySignature(String headerSysId, String sign, String callbackId) {
        String[] parts = sign.split("\\|", -1);
        if (parts.length != 4) {
            LOGGER.warn("【回调鉴权】仅接受 v2 四段签名 | parts={} | sign={}", parts.length, sign);
            return null;
        }
        String tokenSysId = parts[0];
        String timestamp = parts[1];
        String nonce = parts[2];
        String signature = parts[3];
        if (!sysId.equals(headerSysId) || !sysId.equals(tokenSysId) || nonce.length() < 16 || nonce.length() > 128) {
            LOGGER.warn("【回调鉴权】sysId 或 nonce 非法 | expectedSysId={} | headerSysId={} | tokenSysId={} | nonceLength={}",
                    sysId, headerSysId, tokenSysId, nonce.length());
            return null;
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            LOGGER.warn("【回调鉴权】时间戳格式非法 | timestamp={}", timestamp);
            return null;
        }
        if (Math.abs(System.currentTimeMillis() - ts) > MAX_TIMESTAMP_SKEW_MS) {
            LOGGER.warn("【回调鉴权】时间戳超出允许窗口 | timestamp={}", timestamp);
            return null;
        }
        String expected = hmacSha256Upper(sysId + "|" + timestamp + "|" + nonce + "|" + callbackId,
                accessKeySecret);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            LOGGER.warn("【回调鉴权】签名校验失败 | expectedPrefix={} | actualPrefix={} | callbackId={}",
                    expected.substring(0, 8), signature.substring(0, Math.min(8, signature.length())), callbackId);
            return null;
        }
        return nonce;
    }

    private boolean reserveNonce(String callbackSysId, String nonce) {
        if (redisTemplate == null) {
            LOGGER.error("【回调鉴权】RedisTemplate 未配置，拒绝回调");
            return false;
        }
        try {
            Boolean reserved = redisTemplate.opsForValue().setIfAbsent(
                    NONCE_KEY_PREFIX + callbackSysId + ":" + nonce, "1", NONCE_TTL);
            if (!Boolean.TRUE.equals(reserved)) {
                LOGGER.warn("【回调鉴权】nonce 占用失败 | callbackSysId={} | nonce={}", callbackSysId, nonce);
            }
            return Boolean.TRUE.equals(reserved);
        } catch (DataAccessException e) {
            LOGGER.error("【回调鉴权】Redis 不可用，拒绝回调", e);
            return false;
        }
    }

    /**
     * 验证请求体 callbackId 与已验签的 {@code X-Callback-Id} 相同。
     *
     * <p>拦截器不能安全地读取并缓存请求体，因此先对 header 中的 callbackId 验签，
     * 再由 Controller 在 JSON 反序列化后执行此比较。二者必须完全一致，避免已认证
     * 的签名被替换到另一份回调请求体上。</p>
     */
    public static boolean isCallbackIdBound(HttpServletRequest request, String callbackId) {
        Object authenticatedCallbackId = request.getAttribute(CALLBACK_ID_ATTRIBUTE);
        return callbackId != null && callbackId.equals(authenticatedCallbackId);
    }

    /** 返回已通过服务端签名校验的调用方系统标识。 */
    public static String getAuthenticatedSysId(HttpServletRequest request) {
        Object authenticatedSysId = request.getAttribute(CALLBACK_SYS_ID_ATTRIBUTE);
        return authenticatedSysId instanceof String ? (String) authenticatedSysId : null;
    }

    private boolean reject(HttpServletResponse response, String message) throws Exception {
        LOGGER.warn("【回调鉴权】拒绝请求 | reason={}", message);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(ApiResponse.fail("401", message, null)));
        return false;
    }

    private static String hmacSha256Upper(String message, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8))).toUpperCase();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 computation failed", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
