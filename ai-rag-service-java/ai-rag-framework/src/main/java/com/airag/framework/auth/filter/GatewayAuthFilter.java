package com.airag.framework.auth.filter;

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
 * Web 网关鉴权过滤器。
 *
 * <p>平台 web-gw 网关在转发前端请求时会注入 {@code web-sign-server-auth} 头，
 * 证明该请求已经过网关认证。此 Filter 检测该头存在后设置
 * {@code CROSS_SYSTEM_AUTH} 请求属性，使 {@code SaTokenConfig} 的第二个拦截器
 * 跳过 {@code StpUtil.checkLogin()}。</p>
 *
 * <p>用户身份由 Sa-Token Cookie 承载，
 * {@code SsoSyncFilter} 负责从 Cookie 恢复会话并同步到 RequestContext。</p>
 *
 * @author Copilot
 * @since 2026-07-30
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayAuthFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(GatewayAuthFilter.class);

    private static final String CROSS_SYSTEM_AUTH_ATTR = "CROSS_SYSTEM_AUTH";

    private static final Set<String> SKIP_SUFFIXES = Set.of(
            "/login", "/rag/auth", "/health"
    );

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest req = (HttpServletRequest) request;
        String path = req.getRequestURI();

        for (String suffix : SKIP_SUFFIXES) {
            if (path.contains(suffix)) {
                chain.doFilter(request, response);
                return;
            }
        }

        // 诊断日志：确认到达后端时关键头是否存在
        String webSign = req.getHeader("web-sign-server-auth");
        Cookie[] cookies = req.getCookies();
        boolean hasAuthCookie = false;
        int authCount = 0;
        if (cookies != null) {
            for (Cookie c : cookies) {
                if ("Authorization".equals(c.getName())) {
                    authCount++;
                    hasAuthCookie = true;
                }
            }
        }

        log.info("[GatewayAuthFilter] path={} | web-sign-server-auth={} | auth-cookies={}",
                path,
                webSign != null ? "存在" : "缺失",
                cookies == null ? 0 : authCount);

        if (webSign != null && !webSign.isEmpty()) {
            req.setAttribute(CROSS_SYSTEM_AUTH_ATTR, Boolean.TRUE);
            log.info("[GatewayAuthFilter] 网关请求放行: path={}", path);
        } else {
            log.warn("[GatewayAuthFilter] web-sign-server-auth 缺失: path={}", path);
        }

        chain.doFilter(request, response);
    }
}
