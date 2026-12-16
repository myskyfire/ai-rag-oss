package com.airag.application.chatbot;

import com.airag.application.mcp.client.ExternalMcpClientManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chatbot Agent 工具注册配置。
 *
 * <p>将 {@link ChatbotAgent} 上标注 {@code @Tool} 的方法注册为 Spring AI 工具，
 * 供 ChatClient 调用；同时合并 L3 侧载的外部 MCP Server 工具
 * （{@link ExternalMcpClientManager}），使 LLM 可调用社区外部工具。</p>
 *
 * <p>外部工具以 lambda 延迟解析：启动期不建立网络连接，首次问答时才由 manager
 * 懒连接并缓存，避免外部 MCP 不可用拖慢应用启动。</p>
 *
 * <p>设计依据：{@code RAG智能聊天机器人（Chatbot）设计方案.md} §6、
 * {@code 二开扩展体系设计.md} §4（L3 侧载）。</p>
 *
 * @author Copilot
 * @since 2026-07-28
 */
@Configuration
public class ChatbotToolConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatbotToolConfig.class);

    @Bean
    public ToolCallbackProvider chatbotTools(ChatbotAgent chatbotAgent,
                                             ExternalMcpClientManager externalMcpClientManager) {
        // 本地 @Tool 方法在启动期即可解析（无 I/O）
        final ToolCallback[] local = MethodToolCallbackProvider.builder()
                .toolObjects(chatbotAgent)
                .build()
                .getToolCallbacks();

        // ToolCallbackProvider 是函数式接口：getToolCallbacks() 延迟到每次问答构建 ChatClient 时调用，
        // 外部 MCP 工具由 manager 懒连接 + 缓存，失败降级为空，不阻断启动与对话。
        return () -> {
            ToolCallback[] external = externalMcpClientManager.externalToolCallbacks();
            if (external.length == 0) {
                return local;
            }
            List<ToolCallback> all = new ArrayList<>(local.length + external.length);
            Collections.addAll(all, local);
            Collections.addAll(all, external);
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("【工具注册】合并外部 MCP 工具 | local={} | external={}",
                        local.length, external.length);
            }
            return all.toArray(new ToolCallback[0]);
        };
    }
}
