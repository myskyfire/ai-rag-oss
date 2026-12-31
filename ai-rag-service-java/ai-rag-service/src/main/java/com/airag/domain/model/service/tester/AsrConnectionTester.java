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
 * ASR 语音转写模型连通性测试器。
 *
 * <p>ASR 服务走 OpenAI whisper 兼容的 {@code /v1/audio/transcriptions}，
 * 通常不提供模型列表接口，因此这里对其 API 根地址发 GET 探测，
 * 以非 5xx 响应判断服务可达；真正能否转写由入库时 ASR 调用结果验证。</p>
 */
@Component
public class AsrConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(AsrConnectionTester.class);

    @Value("${rag.model.test.asr-timeout-ms:10000}")
    private int timeoutMs;

    @Override
    public String supportedType() {
        return "asr";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();
        String apiUrl = model.getApiUrl();
        if (apiUrl == null || apiUrl.isBlank()) {
            return ModelConnectionTestResult.fail("ASR API 地址不能为空");
        }
        try (HttpResponse resp = HttpRequest.get(apiUrl.trim())
                .contentType(ContentType.JSON.toString())
                .header("Authorization", "Bearer " + (apiKey == null ? "" : apiKey))
                .timeout(timeoutMs)
                .execute()) {
            long latency = System.currentTimeMillis() - start;
            if (resp.getStatus() < 500) {
                log.info("ASR connection test succeeded: modelCode={} status={} latency={}ms",
                        model.getModelCode(), resp.getStatus(), latency);
                return ModelConnectionTestResult.ok("服务可达，HTTP " + resp.getStatus(), latency);
            }
            return ModelConnectionTestResult.fail("ASR 服务返回 HTTP " + resp.getStatus());
        } catch (Exception e) {
            log.error("ASR connection test failed: modelCode={} apiUrl={}", model.getModelCode(), apiUrl, e);
            String msg = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage() : e.getClass().getSimpleName();
            return ModelConnectionTestResult.fail("连接失败: " + msg);
        }
    }
}
