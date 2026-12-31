package com.airag.domain.search.service;

import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 解析下发给 Python 内部增强接口的 LLM 明文配置（model_params）。
 *
 * <p>覆盖 {@code /internal/search/hyde}、{@code /internal/search/route}、
 * {@code /internal/search/multihop} 三个依赖 {@code model_params} 的接口。
 * Python 端只认 {@code model_params}，缺失即保守降级（空假设文档 / rag / false），
 * 所以 Java 侧必须把 kb_model 中的模型配置解析并下发。</p>
 *
 * <p>优先级：KB ext_attrs.llmModel → kb_model 默认 LLM → null；
 * 占位模型、无 api_url、解析异常一律返回 null（调用方保守降级，不影响主链路）。</p>
 */
@Component
public class LlmModelConfigResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(LlmModelConfigResolver.class);

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ModelDomainService modelDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public LlmModelConfigResolver(KnowledgeBaseRepository knowledgeBaseRepository,
                                  ModelDomainService modelDomainService,
                                  ApiKeyResolver apiKeyResolver) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    public Map<String, Object> resolve(List<Long> kbIds) {
        String modelCode = null;
        if (kbIds != null && !kbIds.isEmpty()) {
            try {
                modelCode = knowledgeBaseRepository.getLlmModel(kbIds.get(0));
            } catch (Exception e) {
                LOGGER.debug("Failed to get llmModel from KB config", e);
            }
        }
        if (modelCode == null || modelCode.isBlank()) {
            try {
                ModelVO defaultLlm = modelDomainService.getDefaultByType("llm");
                if (defaultLlm != null) {
                    modelCode = defaultLlm.getModelCode();
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to get default LLM model", e);
            }
        }
        if (modelCode == null || modelCode.isBlank() || modelCode.startsWith("placeholder-")) {
            return null;
        }
        final String resolvedCode = modelCode;
        try {
            ModelVO model = modelDomainService.listByType("llm").stream()
                    .filter(m -> resolvedCode.equals(m.getModelCode()))
                    .findFirst().orElse(null);
            if (model == null || model.getApiUrl() == null || model.getApiUrl().isBlank()) {
                return null;
            }
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("model_name", model.getModelCode());
            config.put("api_url", model.getApiUrl());
            if (model.getApiKeyRef() != null) {
                String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());
                if (apiKey != null) {
                    config.put("api_key", apiKey);
                }
            }
            if (model.getMaxTokens() != null) {
                config.put("max_tokens", model.getMaxTokens());
            }
            return config;
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve LLM model config | modelCode={}", resolvedCode, e);
            return null;
        }
    }
}
