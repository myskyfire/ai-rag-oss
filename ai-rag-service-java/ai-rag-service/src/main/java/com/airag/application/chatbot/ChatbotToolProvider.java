package com.airag.application.chatbot;

import com.airag.application.mcp.client.ExternalMcpClientManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

/**
 * Chatbot Agent 内部工具提供者（本地 @Tool + 当前团队外部 MCP 工具）。
 *
 * <p><b>刻意不实现 {@code ToolCallbackProvider}</b>：Spring AI MCP Server 的
 * {@code ToolCallbackUtils.aggregateToolCallbacks} 会收集容器中所有
 * {@code ToolCallbackProvider} bean 并发布为对外的 MCP 工具。内嵌聊天机器人的
 * 4 个内部工具（searchKnowledgeBase / getHelpDocument / narrowSearchScope / searchWeb）
 * 不属于对外契约（无 ApiKeyCapabilityGuard 能力校验、未在对外文档声明），
 * 若以 {@code ToolCallbackProvider} 注册会被误暴露到 {@code /mcp} 端点
 * （实测工具数 18 而非文档声明的 14）。改为普通组件、仅由 {@link ChatbotAgent}
 * 显式注入，即可把它们从对外 MCP 工具清单中隔离出去。</p>
 *
 * <p>本地 {@code @Tool} 方法在启动期注册；外部 MCP 工具按<b>当前请求团队</b>动态合并——
 * {@link #getToolCallbacks()} 在每次问答构建 ChatClient 时调用，
 * 从 {@link ChatbotTeamContext} 读取本请求 teamId，只挂载该团队配置的外部工具。</p>
 *
 * <p>外部工具以 lambda 延迟解析：启动期不建立网络连接，首次问答时才由 manager
 * 懒连接并缓存，避免外部 MCP 不可用拖慢启动；团队隔离由 manager 的分桶缓存保证。</p>
 */
public class ChatbotToolProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatbotToolProvider.class);

    private final ToolCallback[] local;
    private final ExternalMcpClientManager externalMcpClientManager;

    public ChatbotToolProvider(ChatbotAgent chatbotAgent,
                               ExternalMcpClientManager externalMcpClientManager) {
        this.local = MethodToolCallbackProvider.builder()
                .toolObjects(chatbotAgent)
                .build()
                .getToolCallbacks();
        this.externalMcpClientManager = externalMcpClientManager;
    }

    /**
     * 返回当前请求可用的全部工具：本地内部工具 + 当前团队配置的外部 MCP 工具。
     *
     * @return 工具回调数组
     */
    public ToolCallback[] getToolCallbacks() {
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
    }
}
