package com.airag.domain.item.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.repository.ModelRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * KB 级语义分块 / 内嵌图片增强配置解析测试。
 */
@ExtendWith(MockitoExtension.class)
class SemanticChunkConfigTest {

    @Mock
    private ModelRepository modelRepository;

    @Mock
    private ApiKeyResolver apiKeyResolver;

    private KnowledgeItemDomainService service() {
        return new KnowledgeItemDomainService(
            null, null, null, null, null, null, null,
            apiKeyResolver, modelRepository, null, null, null, null
        );
    }

    private static ModelEntity model(String code, String type, int enabled) {
        ModelEntity entity = new ModelEntity();
        entity.setModelCode(code);
        entity.setModelType(type);
        entity.setApiUrl("https://example.invalid/v1");
        entity.setApiKeyRef("ref://chunk-model");
        entity.setIsEnabled(enabled);
        return entity;
    }

    @Test
    void 语义分块未开启时不下发模型配置() {
        assertNull(service().resolveSemanticChunkConfig("{\"fileProcessingModel\":\"chunk-v1\"}"));
    }

    @Test
    void 语义分块开启但未选模型时不下发() {
        assertNull(service().resolveSemanticChunkConfig("{\"enableSemanticChunk\":true}"));
    }

    @Test
    void 文件处理模型类型不匹配或停用时不下发() {
        when(modelRepository.findByCode("llm-1")).thenReturn(model("llm-1", "llm", 1));
        assertNull(service().resolveSemanticChunkConfig(
            "{\"enableSemanticChunk\":true,\"fileProcessingModel\":\"llm-1\"}"));

        when(modelRepository.findByCode("chunk-off")).thenReturn(model("chunk-off", "file_processing", 0));
        assertNull(service().resolveSemanticChunkConfig(
            "{\"enableSemanticChunk\":true,\"fileProcessingModel\":\"chunk-off\"}"));
    }

    @Test
    void 语义分块开启且模型可用时下发解析后的凭据() {
        when(modelRepository.findByCode("chunk-v1")).thenReturn(model("chunk-v1", "file_processing", 1));
        when(apiKeyResolver.resolve("ref://chunk-model")).thenReturn("test-only-key");

        JSONObject config = service().resolveSemanticChunkConfig(
            "{\"enableSemanticChunk\":true,\"fileProcessingModel\":\"chunk-v1\"}");
        assertTrue(config.getBool("enabled"));
        assertEquals("chunk-v1", config.getStr("model"));
        assertEquals("https://example.invalid/v1", config.getStr("apiUrl"));
        assertEquals("test-only-key", config.getStr("apiKey"));
    }

    @Test
    void 内嵌图片选项仅透传KB已配置字段() {
        JSONObject payload = JSONUtil.createObj();
        ReflectionTestUtils.invokeMethod(service(), "appendEmbeddedImageVlmOptions", payload,
            "{\"enableEmbeddedImageVlm\":true,\"embeddedImageVlmMode\":\"ocr\",\"embeddedImageVlmMaxImages\":500}");
        assertTrue(payload.getBool("enableEmbeddedImageVlm"));
        assertEquals("ocr", payload.getStr("embeddedImageVlmMode"));
        assertEquals(100, payload.getInt("embeddedImageVlmMaxImages"));

        JSONObject empty = JSONUtil.createObj();
        ReflectionTestUtils.invokeMethod(service(), "appendEmbeddedImageVlmOptions", empty, "{}");
        assertFalse(empty.containsKey("enableEmbeddedImageVlm"));
        assertFalse(empty.containsKey("embeddedImageVlmMode"));
        assertFalse(empty.containsKey("embeddedImageVlmMaxImages"));
    }

    @Test
    void 图片向量化显式关闭时不下发模型配置() {
        JSONObject config = ReflectionTestUtils.invokeMethod(service(), "buildMultimodalEmbeddingConfig",
            "{\"enableImageEmbedding\":false,\"multimodalEmbeddingModel\":\"mm-v1\"}");
        assertFalse(config.getBool("enabled"));
        assertFalse(config.containsKey("model"));
        assertFalse(config.containsKey("apiKey"));
    }

    @Test
    void 图片向量化开启且模型可用时下发解析后的凭据() {
        KnowledgeItemDomainService svc = service();
        when(modelRepository.findByCode("mm-v1")).thenReturn(model("mm-v1", "multimodal_embedding", 1));
        when(apiKeyResolver.resolve("ref://chunk-model")).thenReturn("test-only-mm-key");

        JSONObject config = ReflectionTestUtils.invokeMethod(svc, "buildMultimodalEmbeddingConfig",
            "{\"enableImageEmbedding\":true,\"multimodalEmbeddingModel\":\"mm-v1\"}");
        assertTrue(config.getBool("enabled"));
        assertEquals("mm-v1", config.getStr("model"));
        assertEquals("https://example.invalid/v1", config.getStr("apiUrl"));
        assertEquals("test-only-mm-key", config.getStr("apiKey"));
    }

    @Test
    void ASR未配置开关时不下发配置() {
        assertNull(service().resolveAsrConfig("{\"asrModel\":\"asr-v1\"}"));
        assertNull(service().resolveAsrConfig(null));
    }

    @Test
    void ASR显式关闭时下发禁用标记() {
        JSONObject config = service().resolveAsrConfig("{\"enableAsr\":false,\"asrModel\":\"asr-v1\"}");
        assertNotNull(config);
        assertFalse(config.getBool("enabled"));
        assertFalse(config.containsKey("apiKey"));
    }

    @Test
    void ASR开启但模型不可用或缺失时下发禁用标记() {
        when(modelRepository.findByCode("asr-off")).thenReturn(model("asr-off", "asr", 0));
        JSONObject disabled = service().resolveAsrConfig(
            "{\"enableAsr\":true,\"asrModel\":\"asr-off\"}");
        assertNotNull(disabled);
        assertFalse(disabled.getBool("enabled"));

        JSONObject missing = service().resolveAsrConfig("{\"enableAsr\":true}");
        assertNotNull(missing);
        assertFalse(missing.getBool("enabled"));
    }

    @Test
    void ASR开启且模型可用时下发解析后的凭据() {
        when(modelRepository.findByCode("asr-v1")).thenReturn(model("asr-v1", "asr", 1));
        when(apiKeyResolver.resolve("ref://chunk-model")).thenReturn("test-only-asr-key");

        JSONObject config = service().resolveAsrConfig(
            "{\"enableAsr\":true,\"asrModel\":\"asr-v1\"}");
        assertTrue(config.getBool("enabled"));
        assertEquals("asr-v1", config.getStr("model"));
        assertEquals("https://example.invalid/v1", config.getStr("apiUrl"));
        assertEquals("test-only-asr-key", config.getStr("apiKey"));
    }
}
