package com.airag.domain.model.service.tester;

import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;

/**
 * LLM 模型连通性测试器。
 *
 * <p>通过 OpenAiChatModel 发送一条极简对话请求，
 * 通过是否能正常返回来判断模型可用性。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
@Component
public class LlmConnectionTester implements ModelConnectionTester {

    private static final Logger log = LoggerFactory.getLogger(LlmConnectionTester.class);

    @Override
    public String supportedType() {
        return "llm";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        long start = System.currentTimeMillis();

        // info 日志：记录请求前的关键参数，方便排查 401 等问题
        String keyPrefix = apiKey != null && apiKey.length() > 8
                ? apiKey.substring(0, 8) + "..."
                : (apiKey != null ? apiKey : "null");
        log.info("LLM connection test starting: modelCode={} apiUrl={} apiKeyPrefix={} apiKeyLen={}",
                model.getModelCode(), model.getApiUrl(), keyPrefix,
                apiKey != null ? apiKey.length() : 0);

        try {
            OpenAIClient openAIClient = OpenAIOkHttpClient.builder()
                    .baseUrl(model.getApiUrl())
                    .apiKey(apiKey)
                    .build();
            OpenAiChatModel chatModel = OpenAiChatModel.builder()
                    .openAiClient(openAIClient)
                    .options(OpenAiChatOptions.builder()
                            .model(model.getModelCode())
                            .maxTokens(16)
                            .build())
                    .build();

            // 发送一句极简对话来测试连通性
            String answer = ChatClient.builder(chatModel).build()
                    .prompt("hi")
                    .call()
                    .content();
            long latency = System.currentTimeMillis() - start;

            if (answer != null && !answer.isBlank()) {
                log.info("LLM connection test succeeded: modelCode={} apiUrl={} latency={}ms",
                        model.getModelCode(), model.getApiUrl(), latency);
                return ModelConnectionTestResult.ok("连接成功", latency);
            } else {
                log.warn("LLM connection test returned empty response: modelCode={}", model.getModelCode());
                return ModelConnectionTestResult.fail("LLM 返回空响应");
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("LLM connection test failed: modelCode={} apiUrl={}", model.getModelCode(), model.getApiUrl(), e);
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
