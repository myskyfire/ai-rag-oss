package com.airag.application.faq;

import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.framework.config.ApiKeyResolver;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FaqNegativeGeneratorTest {

    @Mock
    private ModelDomainService modelDomainService;
    @Mock
    private KnowledgeBaseDomainService knowledgeBaseDomainService;
    @Mock
    private ApiKeyResolver apiKeyResolver;

    private FaqNegativeGenerator generator() {
        return new FaqNegativeGenerator(modelDomainService, knowledgeBaseDomainService, apiKeyResolver);
    }

    @Test
    void 标准JSON数组解析() {
        List<String> out = FaqNegativeGenerator.parse("[\"不支持退款吗\",\"退款要收费吗\",\"不能退吗\"]");
        assertEquals(3, out.size());
        assertEquals("不支持退款吗", out.get(0));
    }

    @Test
    void markdown代码围栏包裹也能解析() {
        String raw = "```json\n[\"不支持导出吗\", \"只能导出PDF吗\"]\n```";
        List<String> out = FaqNegativeGenerator.parse(raw);
        assertEquals(2, out.size());
        assertEquals("不支持导出吗", out.get(0));
    }

    @Test
    void 纯文本按行回退并去序号() {
        String raw = "1. 不支持退款吗\n2、退款要收费吗\n- 不能退吗";
        List<String> out = FaqNegativeGenerator.parse(raw);
        assertEquals(3, out.size());
        assertTrue(out.contains("不支持退款吗"));
        assertTrue(out.contains("退款要收费吗"));
        assertTrue(out.contains("不能退吗"));
    }

    @Test
    void 去重去噪并限制条数() {
        String raw = "[\"不支持退款吗\",\"不支持退款吗\",\"\",\"   \",\"退款要收费吗\",\"不能退吗\",\"不支持吗\",\"要钱吗\",\"有限制吗\"]";
        List<String> out = FaqNegativeGenerator.parse(raw);
        assertFalse(out.contains(""));
        assertEquals(out.stream().distinct().count(), out.size());
        assertTrue(out.size() <= 5);
    }

    @Test
    void 空响应返回空列表() {
        assertTrue(FaqNegativeGenerator.parse(null).isEmpty());
        assertTrue(FaqNegativeGenerator.parse("   ").isEmpty());
    }

    @Test
    void prompt包含正文且强调短短语约束() {
        String prompt = FaqNegativeGenerator.buildPrompt("如何申请退款", "怎么退钱", "支持7天无理由退款");
        assertTrue(prompt.contains("如何申请退款"));
        assertTrue(prompt.contains("怎么退钱"));
        assertTrue(prompt.contains("支持7天无理由退款"));
        assertTrue(prompt.contains("短短语"));
        assertTrue(prompt.contains("包含"));
    }

    @Test
    void 标准问为空直接返回不可用() {
        FaqNegativeGenerator.FaqNegativeSuggestion r = generator().suggest(1L, "", null, "答案");
        assertEquals("unavailable", r.getStatus());
        assertTrue(r.getNegatives().isEmpty());
        assertTrue(r.getWarning().contains("标准问"));
    }

    @Test
    void 无可用LLM返回不可用且给出明确原因() {
        when(modelDomainService.getDefaultByType("llm")).thenReturn(null);
        FaqNegativeGenerator.FaqNegativeSuggestion r =
                generator().suggest(1L, "如何申请退款", null, "支持退款");
        assertEquals("unavailable", r.getStatus());
        assertTrue(r.getNegatives().isEmpty());
        assertTrue(r.getWarning().contains("LLM"));
    }

    @Test
    void 相似问prompt包含正文且强调完整问句约束() {
        String prompt = FaqNegativeGenerator.buildAliasPrompt("如何申请退款", "支持7天无理由退款");
        assertTrue(prompt.contains("如何申请退款"));
        assertTrue(prompt.contains("支持7天无理由退款"));
        assertTrue(prompt.contains("完整短问句"));
        assertTrue(prompt.contains("反例")); // 明确排除反例
    }

    @Test
    void 相似问解析允许更长上限() {
        String longAlias = "怎么申请退款啊请问".repeat(4); // 36 字
        assertEquals(36, longAlias.length());
        List<String> out = FaqNegativeGenerator.parse("[\"" + longAlias + "\"]", 40);
        assertEquals(1, out.size());
        assertEquals(longAlias, out.get(0));
        // 默认上限（反例）仍会截断到 24
        assertEquals(24, FaqNegativeGenerator.parse("[\"" + longAlias + "\"]").get(0).length());
    }

    @Test
    void 相似问标准问为空直接返回不可用() {
        FaqNegativeGenerator.FaqAliasSuggestion r = generator().suggestAliases(1L, "", "答案");
        assertEquals("unavailable", r.getStatus());
        assertTrue(r.getAliases().isEmpty());
        assertTrue(r.getWarning().contains("标准问"));
    }

    @Test
    void 相似问无可用LLM返回不可用且给出明确原因() {
        when(modelDomainService.getDefaultByType("llm")).thenReturn(null);
        FaqNegativeGenerator.FaqAliasSuggestion r = generator().suggestAliases(1L, "如何申请退款", "支持退款");
        assertEquals("unavailable", r.getStatus());
        assertTrue(r.getAliases().isEmpty());
        assertTrue(r.getWarning().contains("LLM"));
    }
}
