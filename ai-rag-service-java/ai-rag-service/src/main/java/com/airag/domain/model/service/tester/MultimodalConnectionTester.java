package com.airag.domain.model.service.tester;

import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.infrastructure.entity.ModelEntity;
import org.springframework.stereotype.Component;

/**
 * 多模态（视觉）模型连通性测试器。
 *
 * <p>多模态视觉模型（如 qwen3-omni / qwen-vl 系列）与 LLM 一样走 OpenAI 兼容的
 * {@code /chat/completions} 协议，且向下兼容纯文本输入。连通性测试只需发送一条
 * 极简文本对话即可验证 endpoint / apiKey / modelCode 是否可用，无需真实图片，
 * 因此直接复用 {@link LlmConnectionTester} 的测试逻辑。</p>
 *
 * <p>此前未实现该类型，导致前端「测试连接」报「不支持的模型类型: multimodal」。</p>
 *
 * @author Copilot
 * @since 2026-12-19
 */
@Component
public class MultimodalConnectionTester implements ModelConnectionTester {

    private final LlmConnectionTester llmConnectionTester;

    public MultimodalConnectionTester(LlmConnectionTester llmConnectionTester) {
        this.llmConnectionTester = llmConnectionTester;
    }

    @Override
    public String supportedType() {
        return "multimodal";
    }

    @Override
    public ModelConnectionTestResult test(ModelEntity model, String apiKey) {
        return llmConnectionTester.test(model, apiKey);
    }
}
