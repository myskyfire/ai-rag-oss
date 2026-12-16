package com.airag.domain.model.service.tester;

import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.gateway.PythonHttpInvoker;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.common.trace.TraceIdHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Reranker 模型连通性测试器。
 *
 * <p>通过 Python 内部服务 {@code /internal/search/rerank} 间接测试 reranker 模型的连通性。
 * 发送一条包含单个测试候选的轻量 rerank 请求，通过是否能正常返回结果来判断模型可用性。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
@Component
public class RerankerConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(RerankerConnectionTester.class);

    private static final String RERANK_PATH = "/internal/search/rerank";

    private final PythonHttpInvoker pythonHttpInvoker;
    private final PythonServiceProperties properties;

    public RerankerConnectionTester(PythonHttpInvoker pythonHttpInvoker, PythonServiceProperties properties) {
        this.pythonHttpInvoker = pythonHttpInvoker;
        this.properties = properties;
    }

    @Override
    public String supportedType() {
        return "reranker";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();

        try {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("trace_id", TraceIdHolder.getOrCreate());
            request.put("caller", properties.getCaller());
            request.put("query", "测试连通性");

            // 构建单个测试候选
            List<Map<String, Object>> candidates = new ArrayList<>();
            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("item_id", "__test__");
            candidate.put("title", "连通性测试");
            candidate.put("content", "这是一条连通性测试文本，用于验证 reranker 模型是否可用。");
            candidates.add(candidate);
            request.put("candidates", candidates);

            // 构建 model_params
            Map<String, Object> modelParams = new LinkedHashMap<>();
            modelParams.put("model_name", model.getModelCode());
            if (model.getApiUrl() != null && !model.getApiUrl().isBlank()) {
                modelParams.put("api_url", model.getApiUrl());
            }
            if (apiKey != null && !apiKey.isBlank()) {
                modelParams.put("api_key", apiKey);
            }
            if (model.getMaxTokens() != null) {
                modelParams.put("max_tokens", model.getMaxTokens());
            }
            if (model.getExtConfig() != null) {
                modelParams.put("ext_config", model.getExtConfig());
            }
            request.put("model_params", modelParams);

            String url = properties.getBaseUrl() + RERANK_PATH;
            int timeout = Math.max(properties.getConnectTimeoutMs(), properties.getReadTimeoutMs());
            timeout = Math.max(timeout, 10000); // 至少 10 秒

            Map<String, Object> response = pythonHttpInvoker.postJson(url, request, timeout);
            long latency = System.currentTimeMillis() - start;

            if (response == null) {
                log.warn("Reranker connection test returned null response: modelCode={}", model.getModelCode());
                return ModelConnectionTestResult.fail("Python 服务返回空响应");
            }

            Object rerankCandidates = response.get("candidates");
            if (rerankCandidates instanceof List) {
                log.info("Reranker connection test succeeded: modelCode={} latency={}ms",
                        model.getModelCode(), latency);
                return ModelConnectionTestResult.ok("连接成功", latency);
            } else {
                log.warn("Reranker connection test returned invalid response: modelCode={}", model.getModelCode());
                return ModelConnectionTestResult.fail("Reranker 返回无效响应");
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("Reranker connection test failed: modelCode={}", model.getModelCode(), e);
            return ModelConnectionTestResult.fail("连接失败: " + extractMessage(e));
        }
    }

    private String extractMessage(Exception e) {
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName();
    }
}
