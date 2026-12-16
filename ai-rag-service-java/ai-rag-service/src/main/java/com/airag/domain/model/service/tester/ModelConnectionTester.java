package com.airag.domain.model.service.tester;

import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;

/**
 * 模型连通性测试策略接口。
 *
 * <p>每种模型类型（LLM / Embedding / Reranker / 文件处理）对应一个实现，
 * 由 {@code ModelDomainService.testConnection()} 根据 modelType 分派。</p>
 *
 * <p>Spring 自动注入 {@code List<ModelConnectionTester>}，通过
 * {@link #supportedType()} 做运行时匹配，无需额外的工厂类。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
public interface ModelConnectionTester {

    /**
     * 该测试器支持的模型类型。
     *
     * @return 模型类型字符串（如 "llm", "embedding", "reranker", "file_processing"）
     */
    String supportedType();

    /**
     * 执行连通性测试。
     *
     * @param model  模型实体（含 apiUrl、modelCode、defaultDimension 等配置）
     * @param apiKey 已解析的真实 API 密钥（由调用方通过 {@code ApiKeyResolver} 解析）
     * @return 测试结果，永远不会返回 null
     */
    ModelConnectionTestResult test(ModelEntity model, String apiKey);
}
