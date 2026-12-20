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
 * <p>本地 {@code @Tool} 方法在启动期注册；外部 MCP 工具按<b>当前请求团队</b>动态合并——
 * {@link ToolCallbackProvider#getToolCallbacks()} 在每次问答构建 ChatClient 时调用，
 * 从 {@link ChatbotTeamContext} 读取本请求 teamId，只挂载该团队配置的外部工具。</p>
 *
 * <p>外部工具以 lambda 延迟解析：启动期不建立网络连接，首次问答时才由 manager
 * 懒连接并缓存，避免外部 MCP 不可用拖慢启动；团队隔离由 manager 的分桶缓存保证。</p>
 */
@Configuration
public class ChatbotToolConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatbotToolConfig.class);

    @Bean
    public ToolCallbackProvider chatbotTools(ChatbotAgent chatbotAgent,
                                             ExternalMcpClientManager externalMcpClientManager) {
        final ToolCallback[] local = MethodToolCallbackProvider.builder()
                .toolObjects(chatbotAgent)
                .build()
                .getToolCallbacks();

        return () -> {
            Long teamId = ChatbotTeamContext.get();
            ToolCallback[] external = externalMcpClientManager.externalToolCallbacks(teamId);
            if (external.length == 0) {
                return local;
            }
            List<ToolCallback> all = new ArrayList<>(local.length + external.length);
            Collections.addAll(all, local);
            Collections.addAll(all, external);
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("【工具注册】合并外部 MCP 工具 | teamId={} | local={} | external={}",
                        teamId, local.length, external.length);
            }
            return all.toArray(new ToolCallback[0]);
        };
    }
}
