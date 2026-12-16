package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * K8s 健康检查探针接口。
 *
 * <p>设计依据：{@code RAG接口设计文档（HTTP-MCP）.md} §9.2</p>
 */
@RestController
@RequestMapping("/health")
public class HealthController {

    @GetMapping
    public ApiResponse<Map<String, String>> health() {
        Map<String, String> payload = new LinkedHashMap<String, String>();
        payload.put("status", "UP");
        payload.put("service", "ai-rag-service-java");
        return ApiResponse.success(payload, TraceIdHolder.getOrCreate());
    }
}
