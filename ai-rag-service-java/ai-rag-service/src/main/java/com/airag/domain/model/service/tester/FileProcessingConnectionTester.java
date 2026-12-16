package com.airag.domain.model.service.tester;

import cn.hutool.http.ContentType;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 文件处理模型连通性测试器。
 *
 * <p>向模型 API URL 发送一个简单的 HTTP HEAD/GET 请求，
 * 通过是否能正常响应来判断模型服务是否可达。</p>
 *
 * <p>文件处理模型通常由 Python 内部服务调用，这里只做基础的 HTTP 连通性检测。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
@Component
public class FileProcessingConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(FileProcessingConnectionTester.class);

    @Value("${rag.model.test.file-processing-timeout-ms:10000}")
    private int fileProcessingTimeoutMs;

    @Override
    public String supportedType() {
        return "file_processing";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();

        try {
            // 文件处理模型的 API URL 可能指向独立的服务端点
            // 尝试发送一个带有 Auth header 的 GET 请求来测试连通性
            try (HttpResponse resp = HttpRequest.get(model.getApiUrl())
                    .contentType(ContentType.JSON.toString())
                    .header("Authorization", "Bearer " + apiKey)
                    .timeout(fileProcessingTimeoutMs)
                    .execute()) {

                long latency = System.currentTimeMillis() - start;

                // 任何非 5xx 的响应都视为服务可达
                if (resp.getStatus() < 500) {
                    log.info("File processing connection test succeeded: modelCode={} status={} latency={}ms",
                            model.getModelCode(), resp.getStatus(), latency);
                    return ModelConnectionTestResult.ok(
                            "服务可达，HTTP " + resp.getStatus(), latency);
                } else {
                    log.warn("File processing connection test returned 5xx: status={}", resp.getStatus());
                    return ModelConnectionTestResult.fail("文件处理服务返回 HTTP " + resp.getStatus());
                }
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("File processing connection test failed: modelCode={} apiUrl={}",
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
