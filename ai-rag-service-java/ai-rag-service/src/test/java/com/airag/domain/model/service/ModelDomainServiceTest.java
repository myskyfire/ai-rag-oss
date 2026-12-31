package com.airag.domain.model.service;

import com.airag.common.exception.BizException;
import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.domain.model.dto.ModelTestRequest;
import com.airag.domain.model.dto.UpdateModelCommand;
import com.airag.domain.model.service.tester.ModelConnectionTester;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.config.ApiKeyResolver;
import java.util.Map;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.repository.ModelRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ModelDomainServiceTest {

    @Mock
    private ModelRepository modelRepository;
    @Mock
    private ModelConnectionTester embeddingTester;
    @Mock
    private ModelConnectionTester llmTester;
    @Mock
    private ApiKeyResolver apiKeyResolver;

    private ModelRepository.ModelScope adminScope;

    @BeforeEach
    void stubScope() {
        // 测试环境统一用 admin 作用域（不受归属过滤），聚焦各用例本身的断言
        adminScope = ModelRepository.ModelScope.adminScope();
        org.mockito.Mockito.lenient().when(modelRepository.currentScope()).thenReturn(adminScope);
    }

    @Test
    void shouldRejectDuplicateModelCodeBeforeInserting() {
        CreateModelCommand command = createCommand();
        when(modelRepository.findByCodeInScopeAndSource(org.mockito.ArgumentMatchers.eq("text-embedding-3-small"), any(), any(), org.mockito.ArgumentMatchers.eq("team"))).thenReturn(model(7L));

        assertThrows(BizException.class, () -> service(List.of()).create(command));

        verify(modelRepository, never()).insert(any(ModelEntity.class));
    }

    @Test
    void shouldCreateEnabledNonDefaultModelWithMappedFieldsAndDefaultSortOrder() {
        CreateModelCommand command = createCommand();
        command.setSortOrder(null);
        when(modelRepository.findByCodeInScopeAndSource(org.mockito.ArgumentMatchers.eq("text-embedding-3-small"), any(), any(), org.mockito.ArgumentMatchers.eq("team"))).thenReturn(null);
        when(apiKeyResolver.encrypt("embedding-key")).thenReturn("ENC:sealed-key");
        when(apiKeyResolver.isConfigured("ENC:sealed-key")).thenReturn(true);
        when(apiKeyResolver.mask("ENC:sealed-key")).thenReturn("embe****-key");
        when(modelRepository.insert(any(ModelEntity.class))).thenAnswer(invocation -> {
            ModelEntity entity = invocation.getArgument(0);
            entity.setId(88L);
            return entity;
        });

        ModelVO result = service(List.of()).create(command);

        ArgumentCaptor<ModelEntity> entityCaptor = ArgumentCaptor.forClass(ModelEntity.class);
        verify(modelRepository).insert(entityCaptor.capture());
        ModelEntity saved = entityCaptor.getValue();
        assertEquals("text-embedding-3-small", saved.getModelCode());
        assertEquals("积分向量模型", saved.getModelName());
        assertEquals("embedding", saved.getModelType());
        assertEquals("openai", saved.getProvider());
        assertEquals("https://model.invalid/v1", saved.getApiUrl());
        assertEquals("ENC:sealed-key", saved.getApiKeyRef());
        assertEquals(1536, saved.getDefaultDimension());
        assertEquals(0, saved.getSortOrder());
        assertEquals(1, saved.getIsEnabled());
        assertEquals(0, saved.getIsDefault());
        assertEquals(88L, result.getId());
        assertEquals("积分向量模型", result.getModelName());
        assertEquals("ENC:sealed-key", result.getApiKeyRef());
        assertTrue(result.getApiKeyConfigured());
        assertEquals("embe****-key", result.getApiKeyMasked());
    }

    @Test
    void shouldRejectMissingRequiredModelFieldsWithoutLookingUpOrWriting() {
        CreateModelCommand command = new CreateModelCommand();
        command.setModelCode("   ");
        command.setModelName("未使用");
        command.setModelType("embedding");

        assertThrows(BizException.class, () -> service(List.of()).create(command));

        verify(modelRepository, never()).findByCodeInScopeAndSource(any(), any(), any(), any());
        verify(modelRepository, never()).insert(any(ModelEntity.class));
    }

    @Test
    void shouldUpdateOnlySpecifiedFieldsAndPreserveOthers() {
        ModelEntity existing = model(11L);
        existing.setModelName("旧名称");
        existing.setApiUrl("https://old.invalid/v1");
        existing.setIsEnabled(1);
        existing.setSortOrder(3);
        when(modelRepository.findByIdInScope(11L, adminScope)).thenReturn(existing);
        UpdateModelCommand command = new UpdateModelCommand();
        command.setModelName("新名称");
        command.setIsEnabled(0);
        command.setSortOrder(9);

        ModelVO result = service(List.of()).update(11L, command);

        verify(modelRepository).updateById(existing);
        assertEquals("新名称", existing.getModelName());
        assertEquals("https://old.invalid/v1", existing.getApiUrl());
        assertEquals(0, existing.getIsEnabled());
        assertEquals(9, existing.getSortOrder());
        // 留空 apiKeyRef 表示"不更换"，旧密钥原样保留
        assertEquals("embedding-key", existing.getApiKeyRef());
        verify(apiKeyResolver, never()).encrypt(any());
        assertEquals("新名称", result.getModelName());
        assertEquals("https://old.invalid/v1", result.getApiUrl());
    }

    @Test
    void shouldRejectUpdateAndDeleteForMissingModelWithoutWriting() {
        when(modelRepository.findByIdInScope(404L, adminScope)).thenReturn(null);

        assertThrows(BizException.class, () -> service(List.of()).update(404L, new UpdateModelCommand()));
        assertThrows(BizException.class, () -> service(List.of()).delete(404L));

        verify(modelRepository, never()).updateById(any(ModelEntity.class));
        verify(modelRepository, never()).disable(anyLong());
    }

    @Test
    void shouldDelegateDefaultOperationsAndMapOptionalDefaultModel() {
        ModelEntity defaultModel = model(22L);
        when(modelRepository.findDefaultByType("embedding")).thenReturn(defaultModel);
        when(modelRepository.findDefaultByType("reranker")).thenReturn(null);
        // setDefault/cancelDefault 现在先做归属校验
        when(modelRepository.findByIdInScope(22L, adminScope)).thenReturn(defaultModel);

        ModelDomainService instance = service(List.of());
        instance.setDefault(22L);
        instance.cancelDefault(22L);

        assertEquals(22L, instance.getDefaultByType("embedding").getId());
        assertNull(instance.getDefaultByType("reranker"));
        verify(modelRepository).setDefault(22L);
        verify(modelRepository).cancelDefault(22L);
    }

    @Test
    void shouldResolveKeyAndDispatchOnlyMatchingConnectionTester() {
        ModelEntity entity = model(31L);
        entity.setApiKeyRef("configured-embedding-key");
        when(modelRepository.findByIdInScope(31L, adminScope)).thenReturn(entity);
        when(apiKeyResolver.resolve("configured-embedding-key")).thenReturn("resolved-secret");
        when(llmTester.supportedType()).thenReturn("llm");
        when(embeddingTester.supportedType()).thenReturn("embedding");
        ModelConnectionTestResult expected = ModelConnectionTestResult.ok("连接成功", 8L, 1536);
        when(embeddingTester.test(entity, "resolved-secret")).thenReturn(expected);

        ModelConnectionTestResult result = service(List.of(llmTester, embeddingTester)).testConnection(31L);

        assertSame(expected, result);
        verify(apiKeyResolver).resolve("configured-embedding-key");
        verify(embeddingTester).test(entity, "resolved-secret");
        verify(llmTester, never()).test(any(ModelEntity.class), any());
    }

    @Test
    void shouldReturnFailureWithoutCallingTesterForUnsupportedModelType() {
        ModelEntity entity = model(32L);
        entity.setModelType("unknown_type");
        when(modelRepository.findByIdInScope(32L, adminScope)).thenReturn(entity);
        when(apiKeyResolver.resolve("embedding-key")).thenReturn("resolved-secret");
        when(embeddingTester.supportedType()).thenReturn("embedding");

        ModelConnectionTestResult result = service(List.of(embeddingTester)).testConnection(32L);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("不支持的模型类型: unknown_type"));
        verify(embeddingTester, never()).test(any(ModelEntity.class), any());
    }

    @Test
    void shouldDispatchDirectTestWithPlainKeyWithoutResolvingOrPersisting() {
        ModelTestRequest request = testRequest();
        when(embeddingTester.supportedType()).thenReturn("embedding");
        ModelConnectionTestResult expected = ModelConnectionTestResult.ok("连接成功", 6L, 1536);
        when(embeddingTester.test(any(ModelEntity.class), org.mockito.ArgumentMatchers.eq("sk-plain-direct-key")))
                .thenReturn(expected);

        ModelConnectionTestResult result = service(List.of(embeddingTester)).testConnectionDirect(request);

        assertSame(expected, result);
        ArgumentCaptor<ModelEntity> entityCaptor = ArgumentCaptor.forClass(ModelEntity.class);
        verify(embeddingTester).test(entityCaptor.capture(), org.mockito.ArgumentMatchers.eq("sk-plain-direct-key"));
        ModelEntity draft = entityCaptor.getValue();
        assertEquals("text-embedding-3-small", draft.getModelCode());
        assertEquals("embedding", draft.getModelType());
        assertEquals("https://model.invalid/v1", draft.getApiUrl());
        assertEquals(1536, draft.getDefaultDimension());
        // 明文 key 不经 resolver、不落库
        verify(apiKeyResolver, never()).resolve(any());
        verify(apiKeyResolver, never()).encrypt(any());
        verify(modelRepository, never()).insert(any(ModelEntity.class));
    }

    @Test
    void shouldRejectDirectTestWithMissingRequiredFieldsBeforeDispatching() {
        ModelTestRequest missingType = testRequest();
        missingType.setModelType("   ");
        ModelTestRequest missingKey = testRequest();
        missingKey.setApiUrl(null);

        ModelDomainService instance = service(List.of(embeddingTester));
        assertThrows(BizException.class, () -> instance.testConnectionDirect(null));
        assertThrows(BizException.class, () -> instance.testConnectionDirect(missingType));
        assertThrows(BizException.class, () -> instance.testConnectionDirect(missingKey));

        verify(embeddingTester, never()).supportedType();
        verify(modelRepository, never()).insert(any(ModelEntity.class));
    }

    @Test
    void shouldReturnFailureForDirectTestOfUnsupportedModelType() {
        ModelTestRequest request = testRequest();
        request.setModelType("unknown_type");
        when(embeddingTester.supportedType()).thenReturn("embedding");

        ModelConnectionTestResult result = service(List.of(embeddingTester)).testConnectionDirect(request);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("不支持的模型类型: unknown_type"));
        verify(embeddingTester, never()).test(any(ModelEntity.class), any());
    }

    @Test
    void shouldDispatchMultimodalToItsTester() {
        ModelEntity entity = model(33L);
        entity.setModelType("multimodal");
        when(modelRepository.findByIdInScope(33L, adminScope)).thenReturn(entity);
        when(apiKeyResolver.resolve("embedding-key")).thenReturn("resolved-secret");
        when(llmTester.supportedType()).thenReturn("llm");
        ModelConnectionTester multimodalTester = org.mockito.Mockito.mock(ModelConnectionTester.class);
        when(multimodalTester.supportedType()).thenReturn("multimodal");
        ModelConnectionTestResult expected = ModelConnectionTestResult.ok("连接成功", 5L);
        when(multimodalTester.test(entity, "resolved-secret")).thenReturn(expected);

        ModelConnectionTestResult result = service(List.of(llmTester, multimodalTester)).testConnection(33L);

        assertSame(expected, result);
        verify(multimodalTester).test(entity, "resolved-secret");
        verify(llmTester, never()).test(any(ModelEntity.class), any());
    }

    @Test
    void shouldDispatchMultimodalEmbeddingToItsTester() {
        ModelTestRequest request = testRequest();
        request.setModelType("multimodal_embedding");
        when(embeddingTester.supportedType()).thenReturn("embedding");
        ModelConnectionTester mmEmbeddingTester = org.mockito.Mockito.mock(ModelConnectionTester.class);
        when(mmEmbeddingTester.supportedType()).thenReturn("multimodal_embedding");
        ModelConnectionTestResult expected = ModelConnectionTestResult.ok("连接成功，向量维度: 1024", 6L, 1024);
        when(mmEmbeddingTester.test(any(ModelEntity.class), org.mockito.ArgumentMatchers.eq("sk-plain-direct-key")))
                .thenReturn(expected);

        ModelConnectionTestResult result = service(List.of(embeddingTester, mmEmbeddingTester)).testConnectionDirect(request);

        assertSame(expected, result);
        verify(mmEmbeddingTester).test(any(ModelEntity.class), org.mockito.ArgumentMatchers.eq("sk-plain-direct-key"));
        verify(embeddingTester, never()).test(any(ModelEntity.class), any());
    }

    @Test
    void shouldResolveConfiguredKeyAndKeepUnmappedReferenceForCompatibility() {
        ApiKeyResolver resolver = new ApiKeyResolver();
        resolver.setKeys(Map.of("embedding-key", "sk-configured-secret"));

        assertEquals("sk-configured-secret", resolver.resolve("embedding-key"));
        assertEquals("raw-key-for-compatible-deployment", resolver.resolve("raw-key-for-compatible-deployment"));
        assertNull(resolver.resolve("  "));
        assertTrue(resolver.hasKey("embedding-key"));
        assertFalse(resolver.hasKey("missing-key"));
    }

    @Test
    void shouldEncryptDecryptAndMaskRoundTrip() {
        ApiKeyResolver resolver = new ApiKeyResolver();
        String plain = "sk-1234567890abcdefgh";

        String sealed = resolver.encrypt(plain);

        assertTrue(sealed.startsWith(ApiKeyResolver.CIPHER_PREFIX));
        assertEquals(plain, resolver.resolve(sealed));
        assertTrue(resolver.hasKey(sealed));
        String masked = resolver.mask(sealed);
        assertTrue(masked.startsWith("sk-123"));
        assertTrue(masked.endsWith("efgh"));
        assertTrue(masked.contains("****"));
        assertFalse(masked.contains("7890"));
        // 幂等：重复加密不再二次封装
        assertEquals(sealed, resolver.encrypt(sealed));
    }

    @Test
    void 试用模型与团队模型同名code不冲突() {
        // 回归：team 池 (0,0) 下已有 text-embedding-3-small，trial 池用同名 code 应能创建
        CreateModelCommand command = createCommand();
        when(modelRepository.findByCodeInScopeAndSource("text-embedding-3-small", 0L, 0L, "trial"))
                .thenReturn(null); // trial 池内无同名
        when(modelRepository.insert(any(ModelEntity.class))).thenAnswer(invocation -> {
            ModelEntity e = invocation.getArgument(0);
            e.setId(100L);
            return e;
        });

        ModelVO vo = service(List.of()).createTrial(command);

        assertNotNull(vo);
        verify(modelRepository).findByCodeInScopeAndSource("text-embedding-3-small", 0L, 0L, "trial");
        verify(modelRepository).insert(any(ModelEntity.class));
    }

    @Test
    void 试用模型同池同名code仍拒绝() {
        CreateModelCommand command = createCommand();
        when(modelRepository.findByCodeInScopeAndSource("text-embedding-3-small", 0L, 0L, "trial"))
                .thenReturn(model(9L)); // trial 池内已有同名

        assertThrows(BizException.class, () -> service(List.of()).createTrial(command));

        verify(modelRepository, never()).insert(any(ModelEntity.class));
    }

    private ModelDomainService service(List<ModelConnectionTester> testers) {
        return new ModelDomainService(modelRepository, testers, apiKeyResolver);
    }

    private ModelTestRequest testRequest() {
        ModelTestRequest request = new ModelTestRequest();
        request.setModelType("embedding");
        request.setModelCode("text-embedding-3-small");
        request.setApiUrl("https://model.invalid/v1");
        request.setApiKey("sk-plain-direct-key");
        request.setDefaultDimension(1536);
        return request;
    }

    private CreateModelCommand createCommand() {
        CreateModelCommand command = new CreateModelCommand();
        command.setModelCode("text-embedding-3-small");
        command.setModelName("积分向量模型");
        command.setModelType("embedding");
        command.setProvider("openai");
        command.setApiUrl("https://model.invalid/v1");
        command.setApiKeyRef("embedding-key");
        command.setDefaultDimension(1536);
        command.setMaxTokens(8192);
        command.setDescription("积分知识库向量化");
        command.setExtConfig("{\"dimensions\":1536}");
        command.setSortOrder(7);
        return command;
    }

    private ModelEntity model(Long id) {
        ModelEntity entity = new ModelEntity();
        entity.setId(id);
        entity.setModelCode("text-embedding-3-small");
        entity.setModelName("积分向量模型");
        entity.setModelType("embedding");
        entity.setProvider("openai");
        entity.setApiUrl("https://model.invalid/v1");
        entity.setApiKeyRef("embedding-key");
        entity.setDefaultDimension(1536);
        entity.setMaxTokens(8192);
        entity.setIsEnabled(1);
        entity.setIsDefault(0);
        entity.setDescription("积分知识库向量化");
        entity.setExtConfig("{\"dimensions\":1536}");
        entity.setSortOrder(7);
        return entity;
    }
}
