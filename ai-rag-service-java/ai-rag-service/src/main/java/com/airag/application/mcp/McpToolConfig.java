package com.airag.application.mcp;

import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP Server 工具注册配置。
 *
 * <p>Spring AI MCP Server 需要显式注册 {@link ToolCallbackProvider} Bean，
 * 才能将 {@code @Tool} 注解的方法暴露为 MCP 工具。</p>
 *
 * <p>设计依据：Spring AI 官方文档，
 * {@code MethodToolCallbackProvider.builder().toolObjects(...).build()}</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Configuration
public class McpToolConfig {

    @Bean
    public ToolCallbackProvider ragTools(RagMcpToolService ragMcpToolService) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(ragMcpToolService)
                .build();
    }
}