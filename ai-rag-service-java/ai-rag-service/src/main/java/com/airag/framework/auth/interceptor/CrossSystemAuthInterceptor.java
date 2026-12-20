package com.airag.framework.auth.interceptor;

import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.config.AppConfigProvider;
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

    /** DB 优先的配置来源；无 DB 实现时回退 crossSystemProperties，保持存量行为。 */
    @Autowired(required = false)
    private AppConfigProvider configProvider;

    @Autowired
    private UserInfoResolver userInfoResolver;

    /** P1：用于校验 JWT 绑定的 keyId 是否仍有效（撤销/过期即切断）。 */
    @Autowired(required = false)
    private com.airag.infrastructure.repository.ApiKeyRepository apiKeyRepository;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                            Object handler) throws Exception {
        try {
            boolean authenticated = false;
            // 1. 先尝试从Authorization header中提取Token
            String authHeader = request.getHeader(AUTHORIZATION_HEADER);
            if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
                String token = authHeader.substring(BEARER_PREFIX.length());
                UnifiedIdentity identity = parseServiceToken(token, request);
                if (identity != null) {
                    // P1：若 token 携带 keyId，校验绑定的 API Key 未被撤销/过期
                    if (!isKeyActive(identity)) {
                        if (isMcpRequest(request)) {
                            return rejectUnauthorized(response, "bound api key is revoked or expired");
                        }
                        identity = null;
                    }
                }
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
                    authenticated = true;
                }
            }

            // P0：MCP 端点 fail-closed —— 无有效身份直接 401，不再无条件放行。
            // 内部登录会话（Sa-Token session）也是合法身份来源，先查现有身份再拒绝。
            if (isMcpRequest(request) && crossSystemProperties.isMcpAuthRequired()) {
                if (!authenticated && !hasInternalSessionIdentity()) {
                    return rejectUnauthorized(response, "MCP endpoint requires authentication");
                }
            }
            return true;
        } catch (Exception e) {
            LOGGER.error("身份认证拦截器异常", e);
            // P0：MCP 端点在异常路径同样 fail-closed，避免异常被当作放行
            if (isMcpRequest(request) && crossSystemProperties.isMcpAuthRequired()) {
                return rejectUnauthorized(response, "authentication error");
            }
            // 非 MCP 路径保持存量 fail-open，由后续 PermissionCheckService 决定
            return true;
        }
    }

    /** 是否存在内部登录会话身份（供 MCP 端点作为合法身份来源）。 */
    private boolean hasInternalSessionIdentity() {
        try {
            return unifiedIdentityProvider.getCurrentIdentity() != null;
        } catch (Exception e) {
            LOGGER.debug("检查内部会话身份异常", e);
            return false;
        }
    }

    /** 识别 MCP 端点请求（考虑 context-path，取 servletPath 更稳）。 */
    private static boolean isMcpRequest(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }
        return path.equals("/mcp") || path.startsWith("/mcp/");
    }

    /** fail-closed 拒绝：返回 401，终止请求链。 */
    private static boolean rejectUnauthorized(HttpServletResponse response, String reason) throws Exception {
        LOGGER.warn("【MCP鉴权】拒绝未认证请求 | reason={}", reason);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"401\",\"message\":\"MCP endpoint requires authentication\"}");
        return false;
    }

    /**
     * P1：校验 JWT 携带的 keyId 对应 API Key 仍有效（active 且未过期）。
     *
     * <p>keyId 为空（存量 token 未绑定）时放行，保持向后兼容。keyId 存在但记录
     * 不存在/已撤销/已过期时返回 false，切断该 key 签发出的所有 token。</p>
     */
    private boolean isKeyActive(UnifiedIdentity identity) {
        Long keyId = identity.getBoundKeyId();
        if (keyId == null) {
            return true;
        }
        if (apiKeyRepository == null) {
            LOGGER.warn("【Key生命周期】ApiKeyRepository 未注入，跳过 key 校验 | keyId={}", keyId);
            return true;
        }
        com.airag.infrastructure.entity.ApiKeyEntity key = apiKeyRepository.findById(keyId);
        if (key == null || !"active".equals(key.getStatus())
                || com.airag.infrastructure.repository.ApiKeyRepository.isExpired(key, java.time.LocalDateTime.now())) {
            LOGGER.warn("【Key生命周期】绑定的 API Key 无效，拒绝 | keyId={} | status={}",
                    keyId, key == null ? "missing" : key.getStatus());
            return false;
        }
        return true;
    }

    /** 当前配置来源：优先 DB 版 AppRegistryService，回退静态 properties。 */
    private AppConfigProvider config() {
        return configProvider != null ? configProvider : crossSystemProperties;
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
            // V1.72：团队级 API Key（sk-rag- 前缀）作为统一凭证，可直接 Bearer 调用 MCP/跨系统接口。
            // 权限从 DB 实时读取（capabilities + kb 白名单），改 key 立即生效，无需换 JWT。
            if (token.startsWith("sk-rag-")) {
                return parseApiKeyToken(token);
            }
            if (com.airag.framework.auth.token.ServiceJwtVerifier.looksLikeJwt(token)) {
                return parseJwtToken(token);
            }
            if (!crossSystemProperties.isLegacySimpleTokenEnabled()) {
                LOGGER.warn("简单Token已禁用，仅接受JWT服务Token或 sk-rag API Key");
                return null;
            }
            return parseSimpleToken(token);
        } catch (Exception e) {
            LOGGER.warn("解析服务Token异常", e);
            return null;
        }
    }

    /**
     * V1.72：解析团队级 API Key Bearer 凭证。
     *
     * <p>与 JWT 链路的最大区别：权限（能力 + KB 白名单）从 kb_api_key 表实时读取，
     * 管理页改了能力或吊销 key 立即生效；绑定 userId 决定数据权限归属，
     * teamId 决定团队隔离。JWT 链路保持不动向后兼容。</p>
     */
    private UnifiedIdentity parseApiKeyToken(String apiKey) {
        if (apiKeyRepository == null) {
            LOGGER.warn("【API Key鉴权】ApiKeyRepository 未注入，拒绝");
            return null;
        }
        com.airag.infrastructure.entity.ApiKeyEntity key = apiKeyRepository.findByKey(apiKey);
        if (key == null) {
            LOGGER.warn("【API Key鉴权】无效/已撤销/已过期 | prefix={}",
                    apiKey.length() > 10 ? apiKey.substring(0, 10) + "..." : "***");
            return null;
        }
        Long userId = key.getUserId();
        if (userId == null) {
            LOGGER.warn("【API Key鉴权】key 未绑定用户，拒绝 | keyId={}", key.getId());
            return null;
        }
        UnifiedIdentity identity = buildIdentity("api-key", "key#" + key.getId(), userId, "api-key");
        // 团队维度：以 key 落库时的 teamId 为准（防止用户换团队后旧 key 越权）
        if (key.getTeamId() != null) {
            identity.setInternalTeamId(key.getTeamId());
        }
        // 细粒度能力
        com.airag.infrastructure.entity.ApiKeyScope scope =
                com.airag.infrastructure.entity.ApiKeyScope.of(key);
        identity.setApiKeyFullAccess(scope.isFullAccess());
        if (!scope.isFullAccess()) {
            identity.setApiKeyCapabilities(new java.util.ArrayList<>(scope.getCapabilities()));
        }
        // KB 白名单：非 null（含空集）即启用收窄；空集表示全部拒绝
        if (scope.getAllowedKbIds() != null) {
            identity.setScopeEnforcementEnabled(true);
            identity.setAllowedKbIds(new java.util.ArrayList<>(scope.getAllowedKbIds()));
        }
        identity.setBoundKeyId(key.getId());
        apiKeyRepository.updateLastUsed(apiKey);
        LOGGER.info("【API Key鉴权】通过 | keyId={} | teamId={} | userId={} | capabilities={} | kbScope={}",
                key.getId(), identity.getInternalTeamId(), userId,
                scope.isFullAccess() ? "FULL" : scope.getCapabilities(), scope.getAllowedKbIds());
        return identity;
    }

    /**
     * 阶段2：JWT 服务 Token 解析（验签 + 时效 + 白名单 + 身份构建）。
     */
    private UnifiedIdentity parseJwtToken(String token) {
        // 先从 token 无副作用提取 systemId 用于取密钥
        String previewSystemId = extractSystemIdForSecretLookup(token);
        if (previewSystemId == null || !config().isAllowed(previewSystemId)) {
            LOGGER.warn("未授权的系统调用（JWT）：systemId={}", previewSystemId);
            return null;
        }
        String secret = config().resolveJwtSecret(previewSystemId);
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
        if (!config().isAllowed(systemId)) {
            LOGGER.warn("未授权的系统调用（JWT payload）：systemId={}", systemId);
            return null;
        }

        UnifiedIdentity identity = buildIdentity(systemId, externalUserId, internalUserId, "service-jwt");
        // 双主体：actor 声明可选，缺省按 human/direct（存量 token 无这三个 claim）
        identity.setActorType(result.claimString("actorType"));
        identity.setActorId(result.claimString("actorId"));
        identity.setDelegationMode(result.claimString("delegationMode"));
        // P1：JWT 绑定的 API Key ID（由 exchange 端点从系统配置写入，调用方不可伪造）
        identity.setBoundKeyId(result.claimLong("keyId"));
        // Token 携带的 scopes：从"仅审计留痕"升级为真正参与权限收窄（N2）
        Object scopes = result.claims().get("scopes");
        applyScopes(identity, scopes, systemId);
        LOGGER.info("解析跨系统JWT成功：systemId={}, externalUserId={}, internalUserId={}, teamId={}, role={}, "
                        + "actor={}, scopeEnforcement={}, allowedKbIds={}",
                systemId, externalUserId, internalUserId,
                identity.getInternalTeamId(), identity.getInternalUserRole(),
                identity.hasExplicitActor() ? identity.effectiveActorType() + ":" + identity.getActorId()
                        + "/" + identity.effectiveDelegationMode() : "human/direct",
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
