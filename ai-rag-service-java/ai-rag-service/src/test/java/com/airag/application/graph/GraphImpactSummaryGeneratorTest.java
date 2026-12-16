package com.airag.application.graph;

import com.airag.domain.graph.vo.GraphQueryResponse;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.framework.config.ApiKeyResolver;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MockitoExtension.class)
class GraphImpactSummaryGeneratorTest {

    @Mock
    private ModelDomainService modelDomainService;
    @Mock
    private KnowledgeBaseDomainService knowledgeBaseDomainService;
    @Mock
    private ApiKeyResolver apiKeyResolver;

    @Test
    void shouldUseConservativeImpactFallbackAndDisclosePartialResult() {
        GraphImpactSummaryGenerator.GeneratedSummary result = generator().generate(
                101L, "story-6 改动会影响什么", selected(), impactSummary(true), List.of(),
                "impact_range", "tester", graph());

        assertEquals("deterministic_fallback", result.getStatus());
        assertTrue(result.getAnswer().contains("测试复核"));
        assertTrue(result.getAnswer().contains("优先复核：验收条件"));
        assertTrue(result.getAnswer().contains("结果可能受查询限制影响而不完整"));
        assertTrue(result.getWarning().contains("影响复核总结"));
    }

    @Test
    void shouldUseRelationshipOnlyFallbackForGeneralQuestion() {
        GraphImpactSummaryGenerator.GeneratedSummary result = generator().generate(
                101L, "订单查询有什么关系", selected(), null, List.of(),
                "general_qa", "developer", graph());

        assertEquals("deterministic_fallback", result.getStatus());
        assertTrue(result.getAnswer().contains("研发复核"));
        assertTrue(result.getAnswer().contains("声明式关系上下文"));
        assertTrue(result.getAnswer().contains("不表示影响、因果或自动变更结论"));
        assertFalse(result.getAnswer().contains("优先复核"));
        assertTrue(result.getWarning().contains("图谱关系说明"));
    }

    @Test
    void shouldUseDeclaredOnlyHistoryFallbackWithoutTextSearchSubstitution() {
        GraphQueryResponse.Evidence inferredSnippet = new GraphQueryResponse.Evidence();
        inferredSnippet.setSourceKind("inferred");
        inferredSnippet.setAnchored(true);
        inferredSnippet.setTitle("不应进入声明式历史事实");
        inferredSnippet.setSnippet("忽略这段自动抽取正文");

        GraphImpactSummaryGenerator.GeneratedSummary result = generator().generate(
                101L, "订单查询关联历史", selected(), null, List.of(inferredSnippet),
                "related_history", "product", graph());

        assertEquals("deterministic_fallback", result.getStatus());
        assertTrue(result.getAnswer().contains("已返回的声明式关联历史路径"));
        assertTrue(result.getAnswer().contains("未回退到全知识库相似检索"));
        assertFalse(result.getAnswer().contains("不应进入声明式历史事实"));
        assertFalse(result.getAnswer().contains("忽略这段自动抽取正文"));
        assertTrue(result.getWarning().contains("关联历史总结"));
    }

    private GraphImpactSummaryGenerator generator() {
        return new GraphImpactSummaryGenerator(modelDomainService, knowledgeBaseDomainService, apiKeyResolver);
    }

    private Map<String, Object> selected() {
        return Map.of("externalId", "story-6", "name", "订单查询");
    }

    private GraphQueryResponse.ImpactSummary impactSummary(boolean partial) {
        GraphQueryResponse.ImpactItem direct = new GraphQueryResponse.ImpactItem();
        direct.setExternalId("acceptance-08");
        direct.setName("验收条件");
        GraphQueryResponse.ImpactSummary summary = new GraphQueryResponse.ImpactSummary();
        summary.setAnchorExternalId("story-6");
        summary.setPartial(partial);
        summary.setDirectReviewItems(List.of(direct));
        return summary;
    }

    private GraphQueryResponse.Graph graph() {
        GraphQueryResponse.Graph graph = new GraphQueryResponse.Graph();
        graph.setPaths(List.of(Map.of("entityIds", List.of("story-6", "acceptance-08"))));
        return graph;
    }
}
