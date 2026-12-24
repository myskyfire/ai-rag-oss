package com.airag.framework.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置 — 注册分页插件。
 *
 * <p>此前未注册 {@link PaginationInnerInterceptor}，所有 {@code selectPage} 都不会拼 LIMIT
 * 也不做 count：一次查出全表、{@code total} 恒为 0，导致列表页分页器不显示、总数显示为 0，
 * 平台概览统计还专门写了绕过接口去数数。注册后 {@code selectPage} 正常分页并回填 total。</p>
 *
 * <p>依赖 {@code mybatis-plus-jsqlparser}（pom 已引入）解析分页 SQL。</p>
 *
 * @author Copilot
 * @since 2026-12-24
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 注册 MyBatis-Plus 拦截器链（当前仅分页插件）。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
