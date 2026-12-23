package com.airag.application.chatbot;

import com.airag.application.mcp.client.ExternalMcpClientManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chatbot Agent 工具注册配置。
 *
 * <p>返回的是自定义类型 {@link ChatbotToolProvider} 而非 Spring AI 的
 * {@code ToolCallbackProvider}：后者会被 MCP Server 自动配置聚合发布为对外 MCP 工具，
 * 把内嵌聊天机器人的内部工具（无能力校验、未在对外文档声明）泄露到 {@code /mcp}。
 * 详见 {@link ChatbotToolProvider} 的类注释。</p>
 */
@Configuration
public class ChatbotToolConfig {

    @Bean
    public ChatbotToolProvider chatbotTools(ChatbotAgent chatbotAgent,
                                             ExternalMcpClientManager externalMcpClientManager) {
        return new ChatbotToolProvider(chatbotAgent, externalMcpClientManager);
    }
}
