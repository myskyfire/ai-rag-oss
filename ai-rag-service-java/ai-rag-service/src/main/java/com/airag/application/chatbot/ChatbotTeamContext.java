package com.airag.application.chatbot;

/**
 * Chatbot 请求团队上下文（ThreadLocal）。
 *
 * <p>SSE 推理在独立线程池执行，Sa-Token 登录态不跨线程，因此 teamId 由控制器在
 * HTTP 线程从登录态取出、显式传入推理线程，推理开始时 {@link #set(Long)}、
 * 结束时 {@link #remove()}，供 {@link ChatbotToolConfig} 的懒工具 provider
 * 读取当前团队并挂载对应团队的外部 MCP 工具。</p>
 */
public final class ChatbotTeamContext {

    private static final ThreadLocal<Long> HOLDER = new ThreadLocal<>();

    private ChatbotTeamContext() {}

    public static void set(Long teamId) {
        HOLDER.set(teamId);
    }

    public static Long get() {
        return HOLDER.get();
    }

    public static void remove() {
        HOLDER.remove();
    }
}
