package com.airag.framework.config;

import com.airag.common.audit.AuditTrailInterceptor;
import com.airag.framework.auth.filter.GatewayAuthFilter;
import com.airag.framework.auth.filter.SsoSyncFilter;
import com.airag.framework.auth.interceptor.CrossSystemAuthInterceptor;
import com.airag.framework.interceptor.TraceIdInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置 — 注册 Filter、Interceptor。
 * CORS 由网关统一处理，dev 环境开启本地 CORS。
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Configuration
@Order(Ordered.HIGHEST_PRECEDENCE)
public class WebMvcConfig implements WebMvcConfigurer {

    @Autowired(required = false)
    private CrossSystemAuthInterceptor crossSystemAuthInterceptor;

    @Autowired(required = false)
    private AuditTrailInterceptor auditTrailInterceptor;

    /**
     * Web 网关鉴权 Filter：验证 web-sign-server-auth 头。
     * 必须在 SsoSyncFilter 之前执行，确保网关请求优先放行。
     */
    @Bean
    public FilterRegistrationBean<GatewayAuthFilter> gatewayAuthFilterRegistration(GatewayAuthFilter filter) {
        FilterRegistrationBean<GatewayAuthFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setOrder(Integer.MIN_VALUE - 1);
        reg.addUrlPatterns("/*");
        return reg;
    }

    /**
     * 身份上下文同步 Filter：登录态 / 跨系统 Token → RequestContext。
     * 以最高优先级执行（MIN_VALUE），确保后续链路能拿到用户身份。
     */
    @Bean
    public FilterRegistrationBean<SsoSyncFilter> ssoSyncFilterRegistration(SsoSyncFilter filter) {
        FilterRegistrationBean<SsoSyncFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setOrder(Integer.MIN_VALUE);
        reg.addUrlPatterns("/*");
        return reg;
    }

    /**
     * 本地开发 CORS 配置（仅 dev 环境生效，生产由网关统一处理）。
     */
    @Bean
    @Profile({"dev"})
    public FilterRegistrationBean<CorsFilter> corsFilterRegistration() {
        CorsConfiguration config = new CorsConfiguration();
        config.addAllowedOriginPattern("*");
        config.addAllowedHeader("*");
        config.addAllowedMethod("*");
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);

        FilterRegistrationBean<CorsFilter> reg = new FilterRegistrationBean<>(new CorsFilter(source));
        reg.setOrder(Integer.MIN_VALUE + 1);
        reg.addUrlPatterns("/*");
        return reg;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // traceId 拦截器最先执行（ordered 0），确保所有后续链路都可获取
        registry.addInterceptor(new TraceIdInterceptor())
                .addPathPatterns("/rag/**")
                .addPathPatterns("/mcp/**")
                .addPathPatterns("/internal/**")
                .excludePathPatterns("/rag/auth/**", "/health/**", "/login")
                .order(0);

        // 跨系统身份认证拦截器（api-push 走独立 X-API-Key 鉴权，无跨系统 Token）
        if (crossSystemAuthInterceptor != null) {
            registry.addInterceptor(crossSystemAuthInterceptor)
                    .addPathPatterns("/rag/**")
                    .excludePathPatterns("/rag/api-push/**")
                    .addPathPatterns("/mcp/**");
        }

        // 操作审计拦截器（仅写操作落库，读操作直接透传；api-push 无用户会话，由控制器自行留痕）
        if (auditTrailInterceptor != null) {
            registry.addInterceptor(auditTrailInterceptor)
                    .addPathPatterns("/rag/**")
                    .excludePathPatterns("/rag/auth/**")
                    .excludePathPatterns("/rag/api-push/**");
        }

    }
}
