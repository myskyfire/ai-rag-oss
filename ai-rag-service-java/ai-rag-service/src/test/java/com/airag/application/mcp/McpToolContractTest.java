package com.airag.application.mcp;

import com.airag.application.chatbot.ChatbotToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallbackProvider;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * MCP 对外工具契约回归护栏。
 *
 * <p>Spring AI MCP Server 的 {@code ToolCallbackUtils.aggregateToolCallbacks} 会收集
 * 容器中<b>所有</b> {@link ToolCallbackProvider} bean 并发布到 {@code /mcp}。内嵌聊天
 * 机器人的 4 个内部 {@code @Tool}（searchKnowledgeBase / getHelpDocument /
 * narrowSearchScope / searchWeb）既不在对外文档声明，也没有 ApiKeyCapabilityGuard
 * 能力校验，一旦以 ToolCallbackProvider 注册就会泄露到对外 MCP 端点（实测工具数
 * 从 14 变成 18）。本测试锁定 ChatbotToolProvider 不实现该接口。</p>
 */
@Tag("security-regression")
class McpToolContractTest {

    @Test
    @DisplayName("ChatbotToolProvider 不得是 ToolCallbackProvider（防止内部工具泄露到 /mcp）")
    void chatbotToolProviderMustNotBeExposedAsMcpProvider() {
        assertFalse(ToolCallbackProvider.class.isAssignableFrom(ChatbotToolProvider.class),
                "ChatbotToolProvider 实现了 ToolCallbackProvider，会被 MCP Server 自动聚合，"
                        + "把 chatbot 内部工具暴露到对外 /mcp 端点");
    }
}
