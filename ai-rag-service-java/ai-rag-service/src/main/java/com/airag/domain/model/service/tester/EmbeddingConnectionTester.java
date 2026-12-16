package com.airag.domain.model.service.tester;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.hutool.http.ContentType;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Embedding 模型连通性测试器。
 *
 * <p>向 {@code {apiUrl}/v1/embeddings} 发送一条简单的向量化请求，
 * 通过是否能正常返回 embedding 向量来判断模型可用性，
 * 同时返回实际向量维度供前端展示。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
@Component
public class EmbeddingConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingConnectionTester.class);

    @Value("${rag.model.test.embedding-timeout-ms:10000}")
    private int embeddingTimeoutMs;

    @Override
    public String supportedType() {
        return "embedding";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();

        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", model.getModelCode());
            body.put("input", Collections.singletonList("hello"));

            try (HttpResponse resp = HttpRequest.post(model.getApiUrl())
                    .contentType(ContentType.JSON.toString())
                    .header("Authorization", "Bearer " + apiKey)
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(embeddingTimeoutMs)
                    .execute()) {

                long latency = System.currentTimeMillis() - start;

                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("Embedding connection test returned non-2xx: status={} body={}",
                            resp.getStatus(), resp.body());
                    return ModelConnectionTestResult.fail(
                            "Embedding API 返回异常状态码 " + resp.getStatus());
                }

                JSONObject json = JSONUtil.parseObj(resp.body());
                JSONArray data = json.getJSONArray("data");
                if (data == null || data.isEmpty()) {
                    log.warn("Embedding connection test returned empty data");
                    return ModelConnectionTestResult.fail("Embedding API 返回空 data");
                }

                JSONArray emb = data.getJSONObject(0).getJSONArray("embedding");
                if (emb == null) {
                    log.warn("Embedding connection test returned no embedding field");
                    return ModelConnectionTestResult.fail("Embedding API 返回无 embedding 字段");
                }

                int dimension = emb.size();
                log.info("Embedding connection test succeeded: modelCode={} dimension={} latency={}ms",
                        model.getModelCode(), dimension, latency);
                return ModelConnectionTestResult.ok(
                        "连接成功，向量维度: " + dimension, latency, dimension);
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("Embedding connection test failed: modelCode={} apiUrl={}",
                    model.getModelCode(), model.getApiUrl(), e);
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
