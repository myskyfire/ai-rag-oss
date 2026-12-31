package com.airag.framework.auth.filter;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.framework.auth.model.SimpleLoginUser;
import com.airag.framework.base.RequestContext;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;

/**
 * 身份上下文同步过滤器。
 *
 * <p>只负责把本地登录/Sa-Token 会话身份写入 {@link RequestContext}：</p>
 * <ol>
 *   <li><b>本地登录（Cookie）</b>：通过 {@code /login} 登录后 Sa-Token 写入 Cookie，
 *       本 Filter 从 Cookie 读取 token 并回填 {@link RequestContext}</li>
 *   <li><b>Sa-Token 已有会话</b>：Header 或 Cookie 携带有效 token 时，把会话用户同步到上下文</li>
 * </ol>
 *
 * <p>跨系统 Bearer 凭证（{@code sk-rag-} API Key / HS256 JWT）统一由
 * {@code CrossSystemAuthInterceptor} 解析注入；旧的三段式简单 Token
 * （{@code systemId:externalUserId:internalUserId}）兼容分支已彻底移除。</p>
 *
 * <h3>关键约束</h3>
 * Servlet Filter 阶段 Sa-Token Web 上下文（SaHolder）尚未初始化，
 * <b>不能调用</b> {@code StpUtil.isLogin()} / {@code StpUtil.getTokenValue()} 等依赖上下文的 API。
 * 需通过直接读 Cookie / Header 获取 token，再用 {@code StpUtil.getLoginIdByToken()} 查存储。
 *
 * @since 1.0.0
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class SsoSyncFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(SsoSyncFilter.class);

    private static final String AUTH_COOKIE = "Authorization";
    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private static final Set<String> SKIP_PATH_PREFIXES = Set.of(
            "/login",
            "/rag/auth",
            "/health"
    );

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest req = (HttpServletRequest) request;
        String path = req.getRequestURI();

        for (String prefix : SKIP_PATH_PREFIXES) {
            if (path.startsWith(prefix)) {
                chain.doFilter(request, response);
                return;
            }
        }

        try {
            String token = extractToken(req);

            // 本地登录（Sa-Token Cookie / Header）→ RequestContext
            if (token != null) {
                syncTokenToContext(token, req);
            }

            chain.doFilter(request, response);
        } finally {
            // 请求结束清理 ThreadLocal，避免线程池复用导致身份串号
            RequestContext.clear();
        }
    }

    /**
     * 把 Sa-Token 会话身份同步到 {@link RequestContext} 与请求属性。
     */
    private void syncTokenToContext(String token, HttpServletRequest req) {
        try {
            Object loginId = StpUtil.getLoginIdByToken(token);
            if (loginId == null) {
                return;
            }
            String userId = String.valueOf(loginId);
            String userName = userId;
            try {
                Object sessionUser = StpUtil.getSessionByLoginId(loginId).get("user");
                if (sessionUser instanceof SimpleLoginUser loginUser) {
                    userName = loginUser.getUsername();
                }
            } catch (Exception ignored) {
                // 会话中无 user 详情时退化为用户 ID
            }

            RequestContext ctx = RequestContext.getCurrentContext();
            ctx.setUserId(userId);
            ctx.setUserName(userName);

            // 同步到请求属性，供下游组件按需读取
            req.setAttribute(RequestContext.ATTR_USER_ID, userId);
            req.setAttribute(RequestContext.ATTR_USER_NAME, userName);

            log.debug("身份上下文已同步: userId={}", userId);
        } catch (Exception e) {
            log.debug("token 校验失败: {}", e.getMessage());
        }
    }

    /**
     * 从 Cookie 读取 Sa-Token，遍历所有同名 Cookie 返回第一个<b>有效</b>的 token。
     *
     * <p>浏览器在跨子域场景下可能存在多个 Authorization Cookie，
     * 取第一个找到的 token 可能恰好是过期的那个导致 401。
     * 此方法逐个校验 {@code StpUtil.getLoginIdByToken(token)}，返回首个有效的。</p>
     *
     * <p>不能调 StpUtil.getTokenValue()（Filter 阶段 SaHolder 未初始化）。</p>
     *
     * @return 首个有效的 Sa-Token token，全部无效则返回 null
     */
    private String extractToken(HttpServletRequest request) {
        // 方式 1: 从 Cookie 读取（浏览器登录场景），遍历找有效的
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (AUTH_COOKIE.equals(c.getName())
                        && c.getValue() != null && !c.getValue().isEmpty()) {
                    String token = c.getValue().trim();
                    if (isTokenValid(token)) {
                        return token;
                    }
                    log.debug("Cookie Authorization token 无效，尝试下一个");
                }
            }
            // 全部无效时回退到第一个非空 token，让后续逻辑统一处理
            for (Cookie c : cookies) {
                if (AUTH_COOKIE.equals(c.getName())
                        && c.getValue() != null && !c.getValue().isEmpty()) {
                    return c.getValue().trim();
                }
            }
        }
        // 方式 2: 从 Authorization Header 读取（API 调用场景的 Sa-Token；sk-rag/JWT 由 CrossSystemAuthInterceptor 处理）
        String header = request.getHeader(AUTH_HEADER);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            return header.substring(BEARER_PREFIX.length()).trim();
        }
        return null;
    }

    /**
     * 判断 Sa-Token token 是否有效（对应 session 存在）。
     */
    private boolean isTokenValid(String token) {
        try {
            return StpUtil.getLoginIdByToken(token) != null;
        } catch (Exception e) {
            return false;
        }
    }
}
