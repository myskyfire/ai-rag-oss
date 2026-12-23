package com.airag.framework.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * Jackson 全局配置：Long 类型序列化为 String，解决 JavaScript 大整数精度丢失。
 *
 * <p>Snowflake ID（19 位）超过 JS Number.MAX_SAFE_INTEGER（2^53-1 ≈ 9e15），
 * 前端 JSON.parse 后末尾数字丢失，导致 kbId、itemId 等查不到记录。</p>
 *
 * <p>2026-12-15 迁移到 Jackson 3：{@code JsonMapper.builder()} 取代可变的
 * Jackson2ObjectMapperBuilder。jsr310 等模块已内置于 Jackson3，
 * 由 service loader 自动发现，无需显式注册。</p>
 *
 * <p>不再手动声明 {@code JacksonJsonHttpMessageConverter} bean：
 * Boot 4 的 {@code DefaultServerHttpMessageConvertersCustomizer} 会把自定义
 * {@code HttpMessageConverter} bean 通过 {@code addCustomConverter} 前置注册，
 * 使 Jackson 排在 {@code StringHttpMessageConverter} 之前。MCP 传输层
 * （Spring AI {@code WebMvcStreamableServerTransportProvider}）读取请求体时调用
 * {@code ServerRequest.body(String.class)}，Jackson 抢先 canRead 并把 JSON 对象
 * 按 String 反序列化，导致所有 MCP 请求 500（JSON parse error）。
 * 改由 Boot 自动配置通过 {@code withJsonConverter} 把注入的 {@link JsonMapper}
 * 装到正确位置（String 之后），Long→String 规则仍由本 bean 与
 * {@link #longToStringCustomizer()} 保证。</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Configuration
public class JacksonConfig {

    /**
     * 声明带名称的 JsonMapper，供需要显式注入的组件使用（如 ChatbotAgent）。
     * 返回类型 JsonMapper 继承自 ObjectMapper，可按两者注入。
     * 不加 @Primary 以避免与第三方 starter 的 serializingObjectMapper 冲突。
     *
     * <p>该 bean 同时被 Boot 自动配置的 HTTP 消息转换器注入，因此所有
     * {@code @ResponseBody} 输出都走这里的 Long→String 规则。</p>
     */
    @Bean("jacksonObjectMapper")
    public JsonMapper primaryObjectMapper() {
        return longToStringMapper();
    }

    /**
     * 让 Boot 自动配置的 JsonMapper 也带 Long→String 规则，
     * 保证未显式按名注入的组件（如默认 converter）行为一致。
     */
    @Bean
    public JsonMapperBuilderCustomizer longToStringCustomizer() {
        return builder -> builder.addModule(longToStringModule());
    }

    private static JsonMapper longToStringMapper() {
        return JsonMapper.builder().addModule(longToStringModule()).build();
    }

    private static SimpleModule longToStringModule() {
        SimpleModule module = new SimpleModule();
        module.addSerializer(Long.class, ToStringSerializer.instance);
        module.addSerializer(Long.TYPE, ToStringSerializer.instance);
        return module;
    }
}
