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
 * <p>完全复用项目已有的 {@code rag.embedding.*} 配置（与 QdrantGateway 同一套），
 * 不新增模型配置项，也不新建向量库集合。调用失败返回 null，由调用方降级为关键词召回。</p>
 */
@Component
public class MemoryEmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(MemoryEmbeddingClient.class);

    @Value("${rag.embedding.api-url:}")
    private String apiUrl;

    @Value("${rag.embedding.api-key:}")
    private String apiKey;

    @Value("${rag.embedding.model:}")
    private String model;

    @Value("${rag.embedding.timeout-ms:10000}")
    private int timeoutMs;

    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public MemoryEmbeddingClient(
        @Autowired(required = false) ModelDomainService modelDomainService,
        @Autowired(required = false) ApiKeyResolver apiKeyResolver) {
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** OpenAI 兼容 embeddings 接口；失败返回 null。 */
    public List<Float> embed(String text) {
        String resolvedModel = resolveModel();
        String resolvedUrl = resolveApiUrl(resolvedModel);
        String resolvedKey = resolveApiKey(resolvedModel);
        if (text == null || text.isBlank() || resolvedUrl == null || resolvedUrl.isBlank()
            || resolvedModel == null || resolvedModel.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("model", resolvedModel);
            body.put("input", Collections.singletonList(text));

            try (HttpResponse resp = HttpRequest.post(resolvedUrl)
                    .contentType(ContentType.JSON.toString())
                    .header("Authorization", "Bearer " + (resolvedKey == null ? "" : resolvedKey))
                    .body(JSONUtil.toJsonStr(body))
                    .timeout(timeoutMs)
                    .execute()) {
                if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                    log.warn("【长期记忆】Embedding 非 2xx | status={} body={}",
                        resp.getStatus(), resp.body());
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

    /** 与 QdrantGateway 一致：优先使用 kb_model 中用户配置的 embedding 模型。 */
    private String resolveModel() {
        ModelVO vo = findModel();
        return vo != null && vo.getModelCode() != null && !vo.getModelCode().isBlank()
            ? vo.getModelCode() : model;
    }

    private String resolveApiUrl(String modelCode) {
        ModelVO vo = findModel();
        if (vo != null && vo.getApiUrl() != null && !vo.getApiUrl().isBlank()) {
            return vo.getApiUrl();
        }
        return apiUrl;
    }

    private String resolveApiKey(String modelCode) {
        ModelVO vo = findModel();
        if (vo != null && apiKeyResolver != null && vo.getApiKeyRef() != null
            && !vo.getApiKeyRef().isBlank()) {
            String resolved = apiKeyResolver.resolve(vo.getApiKeyRef());
            if (resolved != null && !resolved.isBlank()) {
                return resolved;
            }
        }
        return apiKey;
    }

    private ModelVO findModel() {
        if (modelDomainService == null || model == null || model.isBlank()) {
            return null;
        }
        try {
            return modelDomainService.listByType("embedding").stream()
                .filter(m -> model.equals(m.getModelCode()))
                .findFirst()
                .orElse(null);
        } catch (Exception e) {
            log.debug("【长期记忆】读取 kb_model embedding 配置失败，回退全局配置", e);
            return null;
        }
    }
}
