package com.airag.framework.auth.interceptor;

import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.framework.auth.service.UserInfoResolver;
import com.airag.framework.auth.token.ServiceJwtVerifier;
import com.airag.framework.base.RequestContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 跨系统身份认证拦截器。
 *
 * 在请求处理前，从Authorization header中提取身份信息并注入到RequestContext中。
 * 支持三种身份来源：
 * 1. 内部登录用户（Sa-Token session）
 * 2. 第三方系统Token调用（Bearer Token）—— 需通过 {@link CrossSystemProperties} 系统准入校验
 * 3. MCP客户端调用（已由网关认证）
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Component
public class CrossSystemAuthInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(CrossSystemAuthInterceptor.class);
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String TRACE_ID_HEADER = "X-Trace-Id";

    /** 请求属性 key，标识当前请求已通过跨系统鉴权 */
    public static final String CROSS_SYSTEM_AUTH_ATTR = "CROSS_SYSTEM_AUTH";

    @Autowired
    private UnifiedIdentityProvider unifiedIdentityProvider;

    @Autowired
    private CrossSystemProperties crossSystemProperties;

    @Autowired
    private UserInfoResolver userInfoResolver;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                            Object handler) throws Exception {
        try {
            // 1. 先尝试从Authorization header中提取Token
            String authHeader = request.getHeader(AUTHORIZATION_HEADER);
            if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
                String token = authHeader.substring(BEARER_PREFIX.length());
                UnifiedIdentity identity = parseServiceToken(token, request);
                if (identity != null) {
                    // 通过 ThreadLocal 注入跨系统身份，不依赖 Sa-Token session
                    unifiedIdentityProvider.setCrossSystemIdentity(identity);
                    // 设置请求属性，供 SaTokenConfig 跳过 checkLogin
                    request.setAttribute(CROSS_SYSTEM_AUTH_ATTR, Boolean.TRUE);
                    // 设置 RequestContext 标识，标记当前请求已通过跨系统鉴权
                    RequestContext ctx =
                            RequestContext.getCurrentContext();
                    ctx.setUserId(String.valueOf(identity.getInternalUserId()));
                    ctx.setUserName(identity.getExternalSystemId() + ":" + identity.getExternalUserId());
                    logCrossSystemCall(request, identity);
                }
            }

            return true;
        } catch (Exception e) {
            LOGGER.error("身份认证拦截器异常", e);
            // 继续处理请求，由后续的PermissionCheckService决定是否允许访问
            return true;
        }
    }

    /**
     * 解析服务Token（第三方系统Token）。
     *
     * <p>阶段2：JWT（HS256）验证与签名 — token 含两个点号时走此路径：
     * 声明 {@code systemId} / {@code externalUserId} / {@code internalUserId}，
     * 验签密钥取 {@code rag.cross-system.systems[n].jwt-secret}（系统级）或
     * {@code rag.cross-system.jwt-secret}（全局），并校验 exp/nbf/iat。</p>
     *
     * <p>阶段1：简单模式（可经 {@code rag.cross-system.legacy-simple-token-enabled=false} 关闭）
     * - Token格式：{systemId}:{externalUserId}:{internalUserId}
     * - systemId 需在 {@code rag.cross-system.systems} 白名单中配置</p>
     */
    private UnifiedIdentity parseServiceToken(String token, HttpServletRequest request) {
        try {
            if (com.airag.framework.auth.token.ServiceJwtVerifier.looksLikeJwt(token)) {
                return parseJwtToken(token);
            }
            if (!crossSystemProperties.isLegacySimpleTokenEnabled()) {
                LOGGER.warn("简单Token已禁用，仅接受JWT服务Token");
                return null;
            }
            return parseSimpleToken(token);
        } catch (Exception e) {
            LOGGER.warn("解析服务Token异常", e);
            return null;
        }
    }

    /**
     * 阶段2：JWT 服务 Token 解析（验签 + 时效 + 白名单 + 身份构建）。
     */
    private UnifiedIdentity parseJwtToken(String token) {
        // 先从 token 无副作用提取 systemId 用于取密钥
        String previewSystemId = extractSystemIdForSecretLookup(token);
        if (previewSystemId == null || !crossSystemProperties.isAllowed(previewSystemId)) {
            LOGGER.warn("未授权的系统调用（JWT）：systemId={}", previewSystemId);
            return null;
        }
        String secret = crossSystemProperties.resolveJwtSecret(previewSystemId);
        ServiceJwtVerifier.VerificationResult result =
                ServiceJwtVerifier.verify(token, secret, crossSystemProperties.getJwtClockSkewSeconds());
        if (!result.valid()) {
            LOGGER.warn("JWT 校验失败：systemId={} | reason={}", previewSystemId, result.reason());
            return null;
        }

        String systemId = result.claimString("systemId");
        String externalUserId = result.claimString("externalUserId");
        Long internalUserId = result.claimLong("internalUserId");
        if (systemId == null || externalUserId == null || internalUserId == null) {
            LOGGER.warn("JWT 缺少必需声明：systemId={} | hasExternalUserId={} | hasInternalUserId={}",
                    systemId, externalUserId != null, internalUserId != null);
            return null;
        }
        if (!crossSystemProperties.isAllowed(systemId)) {
            LOGGER.warn("未授权的系统调用（JWT payload）：systemId={}", systemId);
            return null;
        }

        UnifiedIdentity identity = buildIdentity(systemId, externalUserId, internalUserId, "service-jwt");
        // Token 携带的 scopes：从"仅审计留痕"升级为真正参与权限收窄（N2）
        Object scopes = result.claims().get("scopes");
        applyScopes(identity, scopes, systemId);
        LOGGER.info("解析跨系统JWT成功：systemId={}, externalUserId={}, internalUserId={}, teamId={}, role={}, "
                        + "scopeEnforcement={}, allowedKbIds={}",
                systemId, externalUserId, internalUserId,
                identity.getInternalTeamId(), identity.getInternalUserRole(),
                identity.isScopeEnforcementEnabled(), identity.getAllowedKbIds());
        return identity;
    }

    /**
     * 将 JWT 的 scopes 声明应用到身份，用于应用侧范围收窄（N2）。
     *
     * <p>scope 语法：{@code kb:<数字ID>} 声明"本应用被允许访问该 KB"。只要 scopes 中出现
     * 任意 {@code kb:} 声明，即对该身份启用收窄；检索白名单须与 allowedKbIds 求交，
     * 没有 {@code kb:} 声明则保持向后兼容（不收窄、沿用用户自身权限）。</p>
     *
     * <p>解析对多种 claim 形态鲁棒：JSON 数组被最小化解析器降级为字符串（如
     * {@code ["kb:1","kb:2"]}）、逗号分隔字符串、或原生 List，统一用正则抽取
     * {@code kb:(\d+)}。</p>
     */
    private static void applyScopes(UnifiedIdentity identity, Object scopes, String systemId) {
        if (scopes == null) {
            return;
        }
        String raw = scopes instanceof java.util.Collection<?> coll
                ? coll.toString()
                : String.valueOf(scopes);
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("kb:(\\d+)").matcher(raw);
        java.util.LinkedHashSet<Long> allowedKbIds = new java.util.LinkedHashSet<>();
        while (matcher.find()) {
            try {
                allowedKbIds.add(Long.parseLong(matcher.group(1)));
            } catch (NumberFormatException ignored) {
                // 超出 long 范围的非法 kb id 声明忽略，不放大权限
            }
        }
        if (!allowedKbIds.isEmpty()) {
            identity.setScopeEnforcementEnabled(true);
            identity.setAllowedKbIds(new java.util.ArrayList<>(allowedKbIds));
            LOGGER.info("跨系统身份启用应用范围收窄：systemId={} | allowedKbIds={}", systemId, allowedKbIds);
        } else {
            // 保留原始 scopes 供审计留痕/能力判定，但不启用 KB 收窄
            LOGGER.info("JWT scopes（审计留痕，未含 kb: 声明不收窄）：systemId={} | scopes={}", systemId, raw);
        }
        if (scopes instanceof java.util.List<?> list) {
            identity.setScopes(list.stream().map(String::valueOf).toList());
        } else {
            identity.setScopes(java.util.List.of(raw));
        }
    }

    /** 无副作用地从 JWT payload 提取 systemId，用于查找验签密钥。 */
    private static String extractSystemIdForSecretLookup(String token) {
        try {
            String payload = token.split("\\.")[1];
            byte[] decoded = java.util.Base64.getUrlDecoder().decode(payload);
            String json = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);
            int keyIndex = json.indexOf("\"systemId\"");
            if (keyIndex < 0) {
                return null;
            }
            int colon = json.indexOf(':', keyIndex);
            int start = json.indexOf('"', colon);
            int end = json.indexOf('"', start + 1);
            return start >= 0 && end > start ? json.substring(start + 1, end) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 阶段1：简单三段 Token 解析。
     */
    private UnifiedIdentity parseSimpleToken(String token) {
        // 阶段1：简单Token格式 (用于测试和演示)
        String[] parts = token.split(":");
        if (parts.length != 3) {
            LOGGER.warn("无效的服务Token格式：{}", token);
            return null;
        }

        String systemId = parts[0];
        String externalUserId = parts[1];
        String internalUserIdStr = parts[2];

        // 系统准入校验：检查 systemId 是否在配置的白名单中
        if (!crossSystemProperties.isAllowed(systemId)) {
            LOGGER.warn("未授权的系统调用：systemId={}", systemId);
            return null;
        }

        // 仅允许映射到 0 号 admin 用户，其余拒绝
        if (!"0".equals(internalUserIdStr)) {
            LOGGER.warn("跨系统调用仅允许映射到 admin(0) 用户，拒绝 internalUserId={}", internalUserIdStr);
            return null;
        }

        Long internalUserId;
        try {
            internalUserId = Long.parseLong(internalUserIdStr);
        } catch (NumberFormatException e) {
            LOGGER.warn("无效的内部用户ID：{}", internalUserIdStr);
            return null;
        }

        UnifiedIdentity identity = buildIdentity(systemId, externalUserId, internalUserId, "service-token");
        LOGGER.info("解析跨系统Token成功：systemId={}, externalUserId={}, internalUserId={}, teamId={}, role={}",
                   systemId, externalUserId, internalUserId, identity.getInternalTeamId(), identity.getInternalUserRole());
        return identity;
    }

    /** 统一构建跨系统身份（含 teamId/role 解析）。 */
    private UnifiedIdentity buildIdentity(String systemId, String externalUserId, Long internalUserId,
                                          String identitySource) {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setExternalUserId(externalUserId);
        identity.setExternalSystemId(systemId);
        identity.setInternalUserId(internalUserId);
        identity.setCrossSystem(true);
        identity.setSourceSystemId(systemId);
        identity.setIdentitySource(identitySource);
        identity.setTokenType("bearer");

        // 通过 UserInfoResolver 查询 internalUserId 对应的 teamId 和 role，
        // 使跨系统调用方与内部用户享有相同的权限隔离能力。
        UserInfoResolver.UserInfo userInfo = userInfoResolver.resolve(internalUserId);
        if (userInfo != null) {
            identity.setInternalTeamId(userInfo.getTeamId());
            identity.setInternalUserRole(userInfo.getRole());
        }
        return identity;
    }

    /**
     * 记录跨系统调用日志（用于审计）。
     */
    private void logCrossSystemCall(HttpServletRequest request, UnifiedIdentity identity) {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        LOGGER.info("跨系统调用 [traceId={}, method={}, path={}, caller={}, source={}]",
                   traceId,
                   request.getMethod(),
                   request.getRequestURI(),
                   identity.getCallerIdentifier(),
                   identity.getSourceSystemId());
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                               Object handler, Exception ex) throws Exception {
        // 请求处理完毕后清空跨系统身份
        unifiedIdentityProvider.clearCrossSystemIdentity();
        // clearCurrentIdentity 内部依赖 StpUtil.getSession()，跨系统调用方无会话会抛异常
        // 用 try-catch 兜底，不影响正常响应
        try {
            unifiedIdentityProvider.clearCurrentIdentity();
        } catch (Exception ignored) {
            // 跨系统调用方无 Sa-Token 会话，忽略
            LOGGER.debug("cross login ignore");
        }
    }
}
