package com.airag.domain.model.service.tester;

import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import org.springframework.stereotype.Component;

/**
 * 多模态 Embedding 模型连通性测试器。
 *
 * <p>多模态 Embedding（图文向量化）与文本 Embedding 一样走 OpenAI 兼容的
 * {@code /embeddings} 协议，向下兼容纯文本输入。连通性测试只需向量化一条
 * 极简文本即可验证 endpoint / apiKey / modelCode 是否可用，因此直接复用
 * {@link EmbeddingConnectionTester} 的测试逻辑。</p>
 *
 * <p>此前未实现该类型，导致前端「测试连接」报「不支持的模型类型: multimodal_embedding」。</p>
 *
 * @author Copilot
 * @since 2026-12-19
 */
@Component
public class MultimodalEmbeddingConnectionTester implements ModelConnectionTester {

    private final EmbeddingConnectionTester embeddingConnectionTester;

    public MultimodalEmbeddingConnectionTester(EmbeddingConnectionTester embeddingConnectionTester) {
        this.embeddingConnectionTester = embeddingConnectionTester;
    }

    @Override
    public String supportedType() {
        return "multimodal_embedding";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        return embeddingConnectionTester.test(model, apiKey);
    }
}
