package com.airag.framework.auth.config;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.SaTokenContextException;
import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Sa-Token 登录拦截配置。
 *
 * <p>本配置负责 Sa-Token 会话级别的登录校验。所有登录方式的用户最终都写入 Sa-Token session
 *（本地账号由 {@code AuthController} 直接写入，跨系统调用由 {@code SsoSyncFilter} 同步）。
 *
 * <h3>双拦截器设计</h3>
 * <ol>
 *   <li><b>/rag/auth/**</b>：仅初始化 Sa-Token 上下文，不校验登录。
 *       控制器（AuthController）自行调用 {@code StpUtil.isLogin()} 判断。</li>
 *   <li><b>/rag/**（排除 /rag/auth/**）</b>：强制校验登录，
 *       未登录则抛出 NotLoginException。</li>
 * </ol>
 * <p>原因：旧实现 override preHandle 对 /rag/auth/** 直接 return true，
 * 跳过了 super.preHandle() 的上下文初始化，导致 StpUtil.isLogin() 始终返回 false。
 *
 * @author Copilot
 * @since 2026-07-13
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SaTokenConfig.class);

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 拦截器 1：/rag/auth/** — 仅初始化 Sa-Token 上下文，不校验登录
        registry.addInterceptor(new SaInterceptor(handle -> { /* no-op: 只初始化上下文 */ }))
                .addPathPatterns("/rag/auth/**");

        // 拦截器 2：其余 /rag/** — 必须登录，但跳过 OPTIONS、网关请求
        registry.addInterceptor(new SaInterceptor(handle -> StpUtil.checkLogin()) {
                    @Override
                    public boolean preHandle(HttpServletRequest request,
                                             HttpServletResponse response,
                                             Object handler) throws Exception {
                        // ASYNC 分发：SSE 等异步请求在 async dispatch 时再次进入拦截器链，
                        // 但此时 SaToken 上下文已随初始线程结束而销毁，直接放行避免报错。
                        if (request.getDispatcherType() == DispatcherType.ASYNC) {
                            return true;
                        }
                        // OPTIONS 预检请求直接放行
                        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
                            return true;
                        }
                        // 网关/跨系统请求：仍需初始化 Sa-Token 上下文（使 StpUtil.getSession() 可用），
                        // 但不强制校验登录（由 GatewayAuthFilter / CrossSystemAuthInterceptor 放行）
                        if (request.getAttribute("CROSS_SYSTEM_AUTH") != null) {
                            try {
                                return super.preHandle(request, response, handler);
                            } catch (NotLoginException | SaTokenContextException e) {
                                log.debug("网关请求 Sa-Token 未登录，放行: uri={}", request.getRequestURI());
                                return true;
                            }
                        }
                        return super.preHandle(request, response, handler);
                    }
                })
                .addPathPatterns("/rag/**")
                .excludePathPatterns(
                        "/rag/auth/**",
                        "/health/**",
                        // 外部系统 API 推送：独立 X-API-Key 鉴权，不走用户会话
                        "/rag/api-push/**"
                );
    }
}