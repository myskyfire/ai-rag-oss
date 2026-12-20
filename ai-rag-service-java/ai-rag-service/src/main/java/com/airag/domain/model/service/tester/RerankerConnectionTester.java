package com.airag.domain.model.service.tester;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reranker 模型连通性测试器。
 *
 * <p>只做「地址 + API Key 是否有效」的探活：直接向模型服务发送
 * {@code GET {apiUrl}/models}（OpenAI 兼容服务的通用端点），
 * 不依赖 Python 内部服务，也不依赖 rerank 的具体接口路径。</p>
 *
 * <p>判定口径：2xx = 地址与 Key 均有效；401/403 = Key 错误；
 * 其他 4xx = 地址或路径问题；5xx = 服务端异常/不可达。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
@Component
public class RerankerConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(RerankerConnectionTester.class);

    @Value("${rag.model.test.reranker-timeout-ms:10000}")
    private int timeoutMs;

    @Override
    public String supportedType() {
        return "reranker";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();
        String url = normalizeModelsUrl(model.getApiUrl());

        try (HttpResponse resp = HttpRequest.get(url)
                .header("Authorization", "Bearer " + (apiKey == null ? "" : apiKey))
                .timeout(timeoutMs)
                .execute()) {
            long latency = System.currentTimeMillis() - start;
            int status = resp.getStatus();

            if (status >= 200 && status < 300) {
                log.info("Reranker connection test succeeded: modelCode={} url={} status={} latency={}ms",
                        model.getModelCode(), url, status, latency);
                return ModelConnectionTestResult.ok("连接成功", latency);
            }
            if (status == 401 || status == 403) {
                log.warn("Reranker connection test auth failed: modelCode={} status={}", model.getModelCode(), status);
                return ModelConnectionTestResult.fail("API Key 无效（HTTP " + status + "）");
            }
            log.warn("Reranker connection test failed: modelCode={} url={} status={}",
                    model.getModelCode(), url, status);
            return ModelConnectionTestResult.fail("连接失败（HTTP " + status + "）");
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("Reranker connection test error: modelCode={} url={}", model.getModelCode(), url, e);
            return ModelConnectionTestResult.fail("连接失败: " + extractMessage(e));
        }
    }

    /** 把 base URL 规范成 /models 探活端点，避免重复拼接。 */
    private String normalizeModelsUrl(String apiUrl) {
        if (apiUrl == null || apiUrl.isBlank()) {
            return "";
        }
        String base = apiUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/models")) {
            return base;
        }
        // 已经指向具体端点（含 /chat/completions、/rerank 等）时，回退到其 base
        int slash = base.lastIndexOf('/');
        String tail = slash >= 0 ? base.substring(slash + 1) : "";
        if (tail.contains("completions") || tail.contains("rerank") || tail.contains("embeddings")) {
            base = base.substring(0, slash);
        }
        return base + "/models";
    }

    private String extractMessage(Exception e) {
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName();
    }
}
