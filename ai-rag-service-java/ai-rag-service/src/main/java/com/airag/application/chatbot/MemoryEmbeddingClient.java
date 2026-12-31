package com.airag.application.chatbot;

import cn.hutool.http.ContentType;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.config.ApiKeyResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 长期记忆向量化客户端。
 *
 * <p>模型、apiUrl、apiKey 唯一来源为模型管理页（kb_model）：优先默认 embedding 模型，
 * 其次第一个启用的 embedding 模型；未配置时记录告警并返回 null，由调用方降级为关键词召回。
 * 不再读取 {@code rag.embedding.*} 配置文件兜底。仅超时时间属于基础设施参数，可由
 * {@code rag.memory.embedding-timeout-ms} 配置。</p>
 */
@Component
public class MemoryEmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(MemoryEmbeddingClient.class);

    @Value("${rag.memory.embedding-timeout-ms:10000}")
    private int timeoutMs;

    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public MemoryEmbeddingClient(
        @Autowired(required = false) ModelDomainService modelDomainService,
        @Autowired(required = false) ApiKeyResolver apiKeyResolver) {
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** OpenAI 兼容 embeddings 接口；失败或无模型配置时返回 null。 */
    public List<Float> embed(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        ModelVO embeddingModel = resolveEmbeddingModel();
        if (embeddingModel == null) {
            log.warn("【长期记忆】未配置可用的 Embedding 模型，跳过向量化并降级为关键词召回（请到模型管理页配置）");
            return null;
        }
        String resolvedModel = embeddingModel.getModelCode();
        String resolvedUrl = embeddingModel.getApiUrl();
        if (resolvedUrl == null || resolvedUrl.isBlank()) {
            log.warn("【长期记忆】Embedding 模型 {} 未配置 apiUrl，跳过向量化并降级为关键词召回", resolvedModel);
            return null;
        }
        String resolvedKey = resolveApiKey(embeddingModel);
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", resolvedModel);
            body.put("input", Collections.singletonList(text));

            HttpRequest request = HttpRequest.post(resolvedUrl)
                    .contentType(ContentType.JSON.toString())
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(timeoutMs);
            if (resolvedKey != null && !resolvedKey.isBlank()) {
                request.header("Authorization", "Bearer " + resolvedKey);
            }
            try (HttpResponse resp = request.execute()) {
                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("【长期记忆】Embedding 非 2xx | model={} status={} body={}",
                        resolvedModel, resp.getStatus(), resp.body());
                    return null;
                }
                JSONObject json = JSONUtil.parseObj(resp.body());
                JSONArray data = json.getJSONArray("data");
                if (data == null || data.isEmpty()) {
                    return null;
                }
                JSONArray embedding = data.getJSONObject(0).getJSONArray("embedding");
                if (embedding == null || embedding.isEmpty()) {
                    return null;
                }
                List<Float> vector = new ArrayList<>(embedding.size());
                for (int i = 0; i < embedding.size(); i++) {
                    vector.add(embedding.getFloat(i));
                }
                return vector;
            }
        } catch (Exception e) {
            log.warn("【长期记忆】Embedding 调用失败，降级为关键词召回 | msg={}", e.getMessage());
            return null;
        }
    }

    /** 从模型管理页（kb_model）解析 embedding 模型：默认模型优先，其次首个启用模型；无则 null。 */
    private ModelVO resolveEmbeddingModel() {
        if (modelDomainService == null) {
            return null;
        }
        try {
            ModelVO defaultModel = modelDomainService.getDefaultByType("embedding");
            if (defaultModel != null && defaultModel.getModelCode() != null && !defaultModel.getModelCode().isBlank()) {
                return defaultModel;
            }
            List<ModelVO> enabled = modelDomainService.listByType("embedding");
            return enabled == null || enabled.isEmpty() ? null : enabled.get(0);
        } catch (Exception e) {
            log.warn("【长期记忆】读取 kb_model embedding 模型失败: {}", e.getMessage());
            return null;
        }
    }

    private String resolveApiKey(ModelVO vo) {
        if (vo != null && apiKeyResolver != null && vo.getApiKeyRef() != null
            && !vo.getApiKeyRef().isBlank()) {
            String resolved = apiKeyResolver.resolve(vo.getApiKeyRef());
            if (resolved != null && !resolved.isBlank()) {
                return resolved;
            }
        }
        return "";
    }
}
