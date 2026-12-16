package com.airag.infrastructure.gateway;

import java.util.Map;

/**
 * Python HTTP 调用执行器。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public interface PythonHttpInvoker {

    /**
     * 发送 JSON POST 请求。
     *
     * @param url 完整请求地址
     * @param payload 请求体
     * @param timeoutMs 超时时间，单位毫秒
     * @return 响应体
     */
    Map<String, Object> postJson(String url, Map<String, Object> payload, int timeoutMs);
}