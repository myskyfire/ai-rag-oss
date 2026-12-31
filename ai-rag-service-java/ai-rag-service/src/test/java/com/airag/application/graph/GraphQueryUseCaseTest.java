package com.airag.application.graph;

import com.airag.common.exception.BizException;
import com.airag.application.search.SearchUseCase;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.domain.graph.dto.GraphQueryCommand;
import com.airag.domain.graph.vo.GraphQueryResponse;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.infrastructure.entity.RelationshipSourceEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.QueryLogRepository;
import com.airag.infrastructure.repository.RelationshipSourceRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GraphQueryUseCaseTest {

    @Mock
    private com.airag.application.kb.KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    @Mock
    private PermissionCheckService permissionCheckService;
    @Mock
    private SearchPermissionFilterService permissionFilterService;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private SearchUseCase searchUseCase;
    @Mock
    private QueryLogRepository queryLogRepository;
    @Mock
    private GraphImpactSummaryGenerator impactSummaryGenerator;
    @Mock
    private RelationshipSourceRepository relationshipSourceRepository;

    @Test
    void shouldAuthorizeAndForwardNormalizedDeclaredRequest() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "nodes", List.of(Map.of("external_id", "story-1", "name", "领取任务")),
                "edges", List.of(),
                "paths", List.of(),
                "evidence", List.of(Map.of("source_kind", "declared", "anchored", true,
                        "item_id", "item-1", "chunk_id", "chunk-1", "snippet", "正文")),
                "truncated", false));

        GraphQueryResponse response = useCase().query(command("story-1"));

        assertEquals("declared", response.getPlan().getSourceKind());
        assertEquals("knowledge_base", response.getPlan().getScope());
        assertEquals("hybrid", response.getPlan().getMode());
        assertEquals(2, response.getPlan().getLimits().getMaxHops());
        assertEquals(1, response.getGraph().getNodes().size());
        assertEquals(1, response.getEvidence().size());
        assertEquals("item-1", response.getEvidence().get(0).getItemId());
        verify(permissionCheckService).requireAccess("kb", 101L, "team", 200L, 300L);
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(pythonServiceGateway).declaredGraphQuery(payload.capture());
        assertEquals("101", payload.getValue().get("kb_id"));
        assertEquals("points-prd", payload.getValue().get("source_namespace"));
        assertEquals(2, payload.getValue().get("max_hops"));
        assertEquals("general_qa", payload.getValue().get("analysis_goal"));
        assertEquals("declared", response.getEvidence().get(0).getSourceKind());
        ArgumentCaptor<SearchRequest> searchPayload = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchUseCase).search(searchPayload.capture());
        assertEquals(List.of(101L), searchPayload.getValue().getKnowledgeBaseIds());
        assertEquals("hybrid", searchPayload.getValue().getSearchMode());
        verify(queryLogRepository).save(any());
    }

    @Test
    void shouldMapDeclaredImpactSummaryAndKeepItAsReviewGuidance() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "candidates", List.of(Map.of("external_id", "story-6", "name", "查看兑换订单")),
                "selected_entity", Map.of("external_id", "story-6", "match_method", "name_in_query"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "truncated", true,
                "impact_summary", Map.of(
                        "anchor_external_id", "story-6", "partial", true, "total_review_count", 1,
                        "direct_review_items", List.of(Map.of(
                                "external_id", "acceptance-08", "external_type", "acceptance", "name", "验收条件",
                                "tier", "DIRECT", "depth", 1, "reason", "存在直接声明式关系，相关对象需优先复核。",
                                "anchored", true, "representative_path", List.of("story-6", "acceptance-08"),
                                "rationales", List.of(Map.of("relations", List.of("constrainedBy"),
                                        "path_entity_ids", List.of("story-6", "acceptance-08")))
                        )),
                        "indirect_review_items", List.of(), "context_items", List.of()
                )));

        GraphQueryCommand command = command("如果查看兑换订单改了，会影响什么");
        command.setAnalysisGoal("impact_range");
        command.setNeedAnswer(false);
        GraphQueryResponse response = useCase().query(command);

        assertEquals("story-6", response.getImpactSummary().getAnchorExternalId());
        assertEquals(1, response.getImpactSummary().getTotalReviewCount());
        assertEquals("acceptance-08", response.getImpactSummary().getDirectReviewItems().get(0).getExternalId());
        assertEquals(List.of("constrainedBy"), response.getImpactSummary().getDirectReviewItems().get(0)
                .getRationales().get(0).getRelations());
        org.junit.jupiter.api.Assertions.assertTrue(response.getWarnings().stream()
                .anyMatch(warning -> warning.contains("可能因限制而不完整")));
        org.junit.jupiter.api.Assertions.assertTrue(response.getWarnings().stream()
                .anyMatch(warning -> warning.contains("影响复核清单")));
    }

    @Test
    void shouldWarnWhenDeclaredEntityResolutionIsAmbiguous() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "candidates", List.of(Map.of("external_id", "story-1", "name", "订单查询")),
                "unresolved_terms", List.of("订单查询改了怎么办"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "truncated", false));

        GraphQueryResponse response = useCase().query(command("订单查询改了怎么办"));

        org.junit.jupiter.api.Assertions.assertTrue(response.getWarnings().stream()
                .anyMatch(warning -> warning.contains("多个声明式实体候选")));
        verify(pythonServiceGateway).declaredGraphQuery(any());
    }

    @Test
    void shouldGenerateSummaryOnlyAfterAuthorizedDeclaredResolution() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(declaredResultWithSelectedImpact());
        GraphQueryCommand summaryCommand = command("story-6 改动会影响什么");
        summaryCommand.setAnalysisGoal("impact_range");
        when(impactSummaryGenerator.generate(eq(101L), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphImpactSummaryGenerator.GeneratedSummary.llm("建议优先复核：验收条件。"));

        GraphQueryResponse response = useCase().query(summaryCommand);

        assertEquals("建议优先复核：验收条件。", response.getAnswer());
        assertEquals("llm_generated", response.getAnswerStatus());
        verify(impactSummaryGenerator).generate(eq(101L), eq("story-6 改动会影响什么"), any(), any(), any(),
                eq("impact_range"), eq("general"), any());
    }

    @Test
    void shouldSkipSummaryForAmbiguousDeclaredResolution() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "candidates", List.of(Map.of("external_id", "story-1", "name", "订单查询")),
                "unresolved_terms", List.of("订单查询改了怎么办"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "truncated", false));

        GraphQueryResponse response = useCase().query(command("订单查询改了怎么办"));

        assertEquals("skipped_unresolved", response.getAnswerStatus());
        verify(impactSummaryGenerator, never()).generate(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldKeepDeterministicFallbackWhenLlmGenerationFails() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(declaredResultWithSelectedImpact());
        GraphQueryCommand fallbackCommand = command("story-6 改动会影响什么");
        fallbackCommand.setAnalysisGoal("impact_range");
        when(impactSummaryGenerator.generate(eq(101L), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphImpactSummaryGenerator.GeneratedSummary.fallback(
                        "优先复核：验收条件。", "LLM 总结暂不可用，已提供确定性影响复核总结。"));

        GraphQueryResponse response = useCase().query(fallbackCommand);

        assertEquals("deterministic_fallback", response.getAnswerStatus());
        assertEquals("优先复核：验收条件。", response.getAnswer());
        org.junit.jupiter.api.Assertions.assertTrue(response.getWarnings().stream()
                .anyMatch(warning -> warning.contains("确定性影响复核总结")));
    }
    @Test
    void shouldNotGenerateSummaryWhenAnswerWasNotRequested() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(declaredResultWithSelectedImpact());
        GraphQueryCommand command = command("story-6 改动会影响什么");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals("not_requested", response.getAnswerStatus());
        verify(impactSummaryGenerator, never()).generate(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldSupportPublishedSourceRoleModeAndGoalValues() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(declaredResultWithSelectedImpact());
        when(pythonServiceGateway.inferredGraphQuery(any())).thenReturn(Map.of(
                "candidates", List.of(Map.of("name", "查看兑换订单", "entity_type", "story")),
                "selected_entity", Map.of("name", "查看兑换订单", "entity_type", "story"),
                "nodes", List.of(Map.of("name", "查看兑换订单", "source_kind", "inferred")),
                "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "reference_impact", Map.of("reference_items", List.of(Map.of("name", "订单详情", "entity_type", "page"))),
                "truncated", false));

        GraphQueryCommand command = command("查看兑换订单改动会影响什么");
        command.setSourceKind("all");
        command.setAudienceRole("tester");
        command.setMode("graph_only");
        command.setAnalysisGoal("impact_range");

        GraphQueryResponse response = useCase().query(command);

        assertEquals("impact_range", response.getPlan().getAnalysisGoal());
        assertEquals("tester", response.getPlan().getAudienceRole());
        assertEquals("impact_range/tester", response.getPlan().getPolicy());
        assertEquals("declared", response.getSourceResults().getDeclared().getSourceKind());
        assertEquals("inferred", response.getSourceResults().getInferred().getSourceKind());
        org.junit.jupiter.api.Assertions.assertTrue(response.getSourceResults().getInferred().isReferenceOnly());
        assertEquals(0, response.getGraph().getNodes().size());
        verify(pythonServiceGateway).declaredGraphQuery(any());
        verify(pythonServiceGateway).inferredGraphQuery(any());
        verifyNoInteractions(searchUseCase);
    }

    @Test
    void shouldKeepDeclaredGeneralAndHistoryResultsOutsideImpactSummary() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "candidates", List.of(Map.of("external_id", "story-1", "name", "订单查询")),
                "selected_entity", Map.of("external_id", "story-1", "name", "订单查询"),
                "nodes", List.of(Map.of("external_id", "story-1", "source_kind", "inferred")),
                "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "graph_text", "订单查询的声明式关系上下文", "truncated", false));
        when(impactSummaryGenerator.generate(eq(101L), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphImpactSummaryGenerator.GeneratedSummary.fallback(
                        "已返回声明式关系上下文。", "LLM 总结暂不可用，已提供确定性图谱关系说明。"));

        GraphQueryResponse general = useCase().query(command("订单查询"));
        GraphQueryCommand historyCommand = command("订单查询");
        historyCommand.setMode("graph_only");
        historyCommand.setAnalysisGoal("related_history");
        historyCommand.setScope("related_history");
        historyCommand.setNeedAnswer(false);
        GraphQueryResponse history = useCase().query(historyCommand);

        assertEquals(null, general.getImpactSummary());
        assertEquals(null, history.getImpactSummary());
        assertEquals("declared", general.getGraph().getNodes().get(0).get("sourceKind"));
        assertEquals("declared", history.getGraph().getNodes().get(0).get("sourceKind"));
        verify(impactSummaryGenerator).generate(eq(101L), eq("订单查询"), any(), eq(null), any(),
                eq("general_qa"), eq("general"), any());
        verify(searchUseCase).search(any());
    }

    @Test
    void shouldStampMalformedGatewayProvenanceAndMapEvidencePathIds() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "selected_entity", Map.of("external_id", "story-1", "source_kind", "inferred"),
                "nodes", List.of(Map.of("external_id", "story-1", "source_kind", "inferred")),
                "edges", List.of(Map.of("id", "edge-1", "source_kind", "inferred")),
                "paths", List.of(Map.of("entity_ids", List.of("story-1"), "source_kind", "inferred",
                        "edges", List.of(Map.of("from_external_id", "story-1", "to_external_id", "acceptance-1",
                                "source_kind", "inferred")))),
                "evidence", List.of(Map.of("source_kind", "inferred", "anchored", false,
                        "item_id", "item-1", "chunk_id", "chunk-1", "path_entity_ids", List.of("story-1"))),
                "truncated", false));

        GraphQueryCommand command = command("story-1");
        command.setNeedAnswer(false);
        GraphQueryResponse response = useCase().query(command);

        assertEquals("declared", response.getPlan().getSelectedEntity().get("sourceKind"));
        assertEquals("story-1", response.getPlan().getSelectedEntity().get("externalId"));
        assertEquals("declared", response.getGraph().getNodes().get(0).get("sourceKind"));
        assertEquals("story-1", response.getGraph().getNodes().get(0).get("externalId"));
        assertEquals("declared", response.getGraph().getEdges().get(0).get("sourceKind"));
        assertEquals("declared", response.getGraph().getPaths().get(0).get("sourceKind"));
        assertEquals(List.of("story-1"), response.getGraph().getPaths().get(0).get("entityIds"));
        List<?> pathEdges = (List<?>) response.getGraph().getPaths().get(0).get("edges");
        assertEquals("declared", ((Map<?, ?>) pathEdges.get(0)).get("sourceKind"));
        assertEquals("story-1", ((Map<?, ?>) pathEdges.get(0)).get("fromExternalId"));
        assertEquals("acceptance-1", ((Map<?, ?>) pathEdges.get(0)).get("toExternalId"));
        assertEquals("declared", response.getEvidence().get(0).getSourceKind());
        org.junit.jupiter.api.Assertions.assertFalse(response.getEvidence().get(0).isAnchored());
        assertEquals(List.of("story-1"), response.getEvidence().get(0).getPathEntityIds());
    }

    @Test
    void shouldOrderInferredReferencePresentationAndKeepItsGoalSafe() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.inferredGraphQuery(any())).thenReturn(Map.of(
                "selected_entity", Map.of("name", "订单详情", "entity_type", "page"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "reference_impact", Map.of("reference_items", List.of(
                        Map.of("name", "需求", "entity_type", "story", "depth", 1),
                        Map.of("name", "验收", "entity_type", "acceptance", "depth", 1))),
                "truncated", false));

        GraphQueryCommand command = command("订单详情");
        command.setMode("graph_only");
        command.setSourceKind("inferred");
        command.setAudienceRole("tester");
        command.setAnalysisGoal("impact_range");
        GraphQueryResponse response = useCase().query(command);

        List<?> items = (List<?>) response.getSourceResults().getInferred().getReferenceImpact().get("referenceItems");
        assertEquals("验收", ((Map<?, ?>) items.get(0)).get("name"));
        assertEquals("inferred", ((Map<?, ?>) items.get(0)).get("sourceKind"));
        assertEquals(true, ((Map<?, ?>) items.get(0)).get("referenceOnly"));
        assertEquals("inferred", response.getSourceResults().getInferred().getReferenceImpact().get("sourceKind"));
        assertEquals(true, response.getSourceResults().getInferred().getReferenceImpact().get("referenceOnly"));
        org.junit.jupiter.api.Assertions.assertTrue(response.getAnswer().contains("测试视角的"));
        org.junit.jupiter.api.Assertions.assertTrue(response.getAnswer().contains("不能据此视为确认影响结论"));
        org.junit.jupiter.api.Assertions.assertTrue(response.getSourceResults().getInferred().isReferenceOnly());
        verifyNoInteractions(searchUseCase);
    }

    @Test
    void shouldRecordAllPartitionNodesWithoutMixingTopLevelGraph() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "nodes", List.of(Map.of("external_id", "story-1"), Map.of("external_id", "acceptance-1")),
                "edges", List.of(), "paths", List.of(), "evidence", List.of(), "truncated", false));
        when(pythonServiceGateway.inferredGraphQuery(any())).thenReturn(Map.of(
                "nodes", List.of(Map.of("name", "订单查询"), Map.of("name", "订单详情"), Map.of("name", "验收条件")),
                "edges", List.of(), "paths", List.of(), "evidence", List.of(), "truncated", false));
        GraphQueryCommand command = command("订单查询");
        command.setSourceKind("all");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals(0, response.getGraph().getNodes().size());
        assertEquals(2, response.getSourceResults().getDeclared().getGraph().getNodes().size());
        assertEquals(3, response.getSourceResults().getInferred().getGraph().getNodes().size());
        ArgumentCaptor<com.airag.infrastructure.entity.QueryLogEntity> audit =
                ArgumentCaptor.forClass(com.airag.infrastructure.entity.QueryLogEntity.class);
        verify(queryLogRepository).save(audit.capture());
        assertEquals(5, audit.getValue().getResultCount());
    }

    @Test
    void shouldDowngradeHybridSearchFailureWithoutDiscardingDeclaredGraph() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "selected_entity", Map.of("external_id", "story-1", "name", "订单查询"),
                "nodes", List.of(Map.of("external_id", "story-1", "name", "订单查询")),
                "edges", List.of(), "paths", List.of(), "evidence", List.of(), "truncated", false));
        when(searchUseCase.search(any(SearchRequest.class))).thenThrow(new RuntimeException("search unavailable"));
        GraphQueryCommand command = command("订单查询");
        command.setMode("hybrid");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals(1, response.getGraph().getNodes().size());
        assertEquals("正文检索补充暂不可用，已保留图谱分析结果。", response.getRagSupplement().getEmptyReason());
        org.junit.jupiter.api.Assertions.assertTrue(response.getWarnings().contains("正文检索补充暂不可用，已保留图谱分析结果。"));
    }

    @Test
    void shouldUseOnlyAnchoredDeclaredEvidenceForRelatedHistoryWithoutSearch() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "selected_entity", Map.of("external_id", "story-1", "name", "订单查询"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(),
                "evidence", List.of(
                        Map.of("anchored", true, "item_id", "item-1", "chunk_id", "chunk-1", "title", "已锚定正文", "snippet", "可复用正文"),
                        Map.of("anchored", false, "item_id", "item-2", "chunk_id", "chunk-2", "title", "未锚定来源", "snippet", "不可复用正文")),
                "truncated", false));
        GraphQueryCommand command = command("订单查询历史");
        command.setAnalysisGoal("related_history");
        command.setScope("related_history");
        command.setMode("hybrid");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals(1, response.getRagSupplement().getSearchResults().size());
        assertEquals("item-1", response.getRagSupplement().getSearchResults().get(0).getItemId());
        verifyNoInteractions(searchUseCase);
    }

    @Test
    void shouldRejectCrossKnowledgeBaseHybridResponseAfterSearch() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(), "truncated", false));
        SearchResponse searchResponse = new SearchResponse();
        when(searchUseCase.search(any(SearchRequest.class))).thenAnswer(invocation -> {
            SearchRequest supplied = invocation.getArgument(0);
            supplied.setKnowledgeBaseIds(List.of(101L, 102L));
            return searchResponse;
        });
        GraphQueryCommand command = command("订单查询");
        command.setMode("hybrid");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals(0, response.getRagSupplement().getSearchResults().size());
        assertEquals("正文补充在权限范围复核后不可用，未返回跨知识库结果。", response.getRagSupplement().getEmptyReason());
    }

    @Test
    void shouldRejectForeignKnowledgeBaseHitFromHybridResponse() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(Map.of(
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(), "truncated", false));
        SearchHitVO foreignHit = new SearchHitVO("item-foreign", "其他知识库正文", "不应返回", 1.0d);
        foreignHit.setKbId("102");
        when(searchUseCase.search(any(SearchRequest.class)))
                .thenReturn(new SearchResponse("订单查询", 1, List.of(foreignHit)));
        GraphQueryCommand command = command("订单查询");
        command.setMode("hybrid");
        command.setNeedAnswer(false);

        GraphQueryResponse response = useCase().query(command);

        assertEquals(0, response.getRagSupplement().getSearchResults().size());
        assertEquals("正文补充在权限范围复核后不可用，未返回跨知识库结果。", response.getRagSupplement().getEmptyReason());
    }

    @Test
    void shouldRejectUnsupportedValuesBeforeReadingKnowledgeBase() {
        GraphQueryCommand invalidSource = command("story-1");
        invalidSource.setSourceKind("unknown");
        assertThrows(BizException.class, () -> useCase().query(invalidSource));

        GraphQueryCommand invalidRole = command("story-1");
        invalidRole.setAudienceRole("architect");
        assertThrows(BizException.class, () -> useCase().query(invalidRole));

        GraphQueryCommand invalidMode = command("story-1");
        invalidMode.setMode("all_modes");
        assertThrows(BizException.class, () -> useCase().query(invalidMode));

        GraphQueryCommand conflict = command("story-1");
        conflict.setScope("related_history");
        conflict.setAnalysisGoal("general_qa");
        assertThrows(BizException.class, () -> useCase().query(conflict));

        verifyNoInteractions(knowledgeBaseQueryUseCase, permissionCheckService,
                permissionFilterService, pythonServiceGateway, searchUseCase, queryLogRepository, impactSummaryGenerator);
    }

    @Test
    void shouldNotCallProcessingPlaneWhenPermissionIsDenied() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        org.mockito.Mockito.doThrow(new BizException("403", "forbidden"))
                .when(permissionCheckService)
                .requireAccess("kb", 101L, "team", 200L, 300L);

        assertThrows(BizException.class, () -> useCase().query(command("story-1")));

        verify(pythonServiceGateway, never()).declaredGraphQuery(any());
        verifyNoInteractions(permissionFilterService, impactSummaryGenerator);
    }

    @Test
    void shouldNotCallProcessingPlaneForSensitiveKnowledgeBase() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(false);
        filter.setSensitivityExcludedKbIds(List.of(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);

        assertThrows(BizException.class, () -> useCase().query(command("story-1")));

        verify(pythonServiceGateway, never()).declaredGraphQuery(any());
        verify(impactSummaryGenerator, never()).generate(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRejectKbOutsideApplicationScopeEvenWhenSingleKbAccessPasses() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.hasApplicationScope()).thenReturn(true);
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(permissionFilterService.resolveAuthorizedKbIds(any(), eq(List.of(101L))))
                .thenReturn(List.of(-1L));

        BizException ex = assertThrows(BizException.class, () -> useCase().query(command("story-1")));

        assertEquals("403", ex.getCode());
        verify(pythonServiceGateway, never()).declaredGraphQuery(any());
        verify(pythonServiceGateway, never()).inferredGraphQuery(any());
    }

    @Test
    void shouldRejectEntityNamesOutsideApplicationScope() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.hasApplicationScope()).thenReturn(true);
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(permissionFilterService.resolveAuthorizedKbIds(any(), eq(List.of(101L))))
                .thenReturn(List.of(-1L));

        assertThrows(BizException.class, () -> useCase().listEntityNames(101L, "story"));

        verify(pythonServiceGateway, never()).graphEntityNames(any(), any());
    }

    @Test
    void shouldRejectMissingNamespaceAndLongRelationBeforeReadingKnowledgeBase() {
        GraphQueryCommand missingNamespace = command("story-1");
        missingNamespace.setSourceNamespace(" ");
        assertThrows(BizException.class, () -> useCase().query(missingNamespace));

        GraphQueryCommand longRelation = command("story-1");
        longRelation.setAllowedRelations(List.of("x".repeat(65)));
        assertThrows(BizException.class, () -> useCase().query(longRelation));

        verifyNoInteractions(knowledgeBaseQueryUseCase, permissionCheckService,
                permissionFilterService, pythonServiceGateway, queryLogRepository, impactSummaryGenerator);
    }

    private Map<String, Object> declaredResultWithSelectedImpact() {
        return Map.of(
                "candidates", List.of(Map.of("external_id", "story-6", "name", "查看兑换订单")),
                "selected_entity", Map.of("external_id", "story-6", "name", "查看兑换订单"),
                "nodes", List.of(), "edges", List.of(), "paths", List.of(), "evidence", List.of(),
                "truncated", false,
                "impact_summary", Map.of(
                        "anchor_external_id", "story-6", "partial", false, "total_review_count", 1,
                        "direct_review_items", List.of(Map.of(
                                "external_id", "acceptance-08", "external_type", "acceptance", "name", "验收条件",
                                "tier", "DIRECT", "depth", 1, "reason", "存在直接声明式关系，相关对象需优先复核。",
                                "anchored", true, "representative_path", List.of("story-6", "acceptance-08"),
                                "rationales", List.of())),
                        "indirect_review_items", List.of(), "context_items", List.of()));
    }

    @Test
    void shouldAutoSelectInferredWhenNoDeclaredSourceSynced() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        when(relationshipSourceRepository.findByKbId(101L, null)).thenReturn(List.of());
        when(pythonServiceGateway.inferredGraphQuery(any())).thenReturn(emptyGraphPayload());

        GraphQueryCommand cmd = command("订单服务");
        cmd.setSourceKind(null);
        cmd.setSourceNamespace(null);
        cmd.setMode("graph_only");

        GraphQueryResponse response = useCaseWithRepo().query(cmd);
        assertEquals("inferred", response.getPlan().getSourceKind());
        assertEquals(null, response.getPlan().getSourceNamespace());
        verify(pythonServiceGateway).inferredGraphQuery(any());
        verify(pythonServiceGateway, never()).declaredGraphQuery(any());
    }

    @Test
    void shouldAutoSelectDeclaredNamespaceWhenSourceSynced() {
        when(knowledgeBaseQueryUseCase.get(101L)).thenReturn(knowledgeBase(101L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
        RelationshipSourceEntity source = new RelationshipSourceEntity();
        source.setStatus("success");
        source.setSourceNamespace("cmdb-prod");
        when(relationshipSourceRepository.findByKbId(101L, null)).thenReturn(List.of(source));
        when(pythonServiceGateway.declaredGraphQuery(any())).thenReturn(emptyGraphPayload());

        GraphQueryCommand cmd = command("订单服务");
        cmd.setSourceKind(null);
        cmd.setSourceNamespace(null);
        cmd.setMode("graph_only");

        GraphQueryResponse response = useCaseWithRepo().query(cmd);
        assertEquals("declared", response.getPlan().getSourceKind());
        assertEquals("cmdb-prod", response.getPlan().getSourceNamespace());
        verify(pythonServiceGateway).declaredGraphQuery(any());
        verify(pythonServiceGateway, never()).inferredGraphQuery(any());
    }

    private static Map<String, Object> emptyGraphPayload() {
        return Map.of("nodes", List.of(), "edges", List.of(), "paths", List.of(),
                "evidence", List.of(), "truncated", false);
    }

    private GraphQueryUseCase useCaseWithRepo() {
        return new GraphQueryUseCase(knowledgeBaseQueryUseCase, permissionCheckService,
                permissionFilterService, pythonServiceGateway, searchUseCase, queryLogRepository,
                impactSummaryGenerator, relationshipSourceRepository);
    }

    private GraphQueryUseCase useCase() {
        return new GraphQueryUseCase(knowledgeBaseQueryUseCase, permissionCheckService,
                permissionFilterService, pythonServiceGateway, searchUseCase, queryLogRepository, impactSummaryGenerator);
    }

    private GraphQueryCommand command(String query) {
        GraphQueryCommand command = new GraphQueryCommand();
        command.setQuery(query);
        command.setKbId(101L);
        command.setSourceKind("declared");
        command.setSourceNamespace("points-prd");
        return command;
    }

    private KnowledgeBaseDetailVO knowledgeBase(Long id) {
        KnowledgeBaseDetailVO kb = new KnowledgeBaseDetailVO();
        kb.setId(id);
        kb.setVisibilityScope("team");
        kb.setTeamId(200L);
        kb.setOwnerId(300L);
        return kb;
    }

    private SearchPermissionFilter adminFilter() {
        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(true);
        return filter;
    }
}
