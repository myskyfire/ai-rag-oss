package com.airag.application.structuredsource.builtin.pointsprd;

import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.application.structuredsource.model.StructuredSourceScope;
import com.airag.application.structuredsource.model.StructuredSourceProjection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.airag.common.exception.BizException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PointsPrdJsonTemplateTest {

    private final PointsPrdJsonTemplate template = new PointsPrdJsonTemplate();

    @Test
    void shouldProjectStableEntitiesAndManifestFromStructuredPrd() {
        StructuredSourceProjection first = template.project(context(), sampleContent());
        StructuredSourceProjection second = template.project(context(), sampleContent());

        assertEquals(first, second);
        assertEquals(5, first.entities().size());
        assertTrue(first.entities().stream().anyMatch(item -> "story-1".equals(item.externalId())));
        assertTrue(first.entities().stream().anyMatch(item -> "feature-1".equals(item.externalId())));
        assertEquals("prd", first.ingestionProfile().presetTemplate());
        assertTrue(first.ingestionProfile().semanticTags().contains("points-prd"));
    }

    @Test
    void shouldProjectStateMachineRelationsFromExplicitExtensionFields() {
        Map<String, Object> content = sampleContent();
        content.put("stateMachine", new java.util.LinkedHashMap<>(Map.of(
                "stateMachineId", "order-sm",
                "name", "订单状态机",
                "mermaidCode", "stateDiagram-v2",
                "transitions", List.of(),
                "relatedFeatureIds", List.of("feature-1"),
                "relatedPageIds", List.of("page-1"))));

        StructuredSourceProjection projection = template.project(context(), content);

        assertTrue(projection.relations().stream().anyMatch(relation ->
                "feature-1".equals(relation.fromExternalId())
                        && "order-sm".equals(relation.toExternalId())
                        && "owns".equals(relation.relation())));
        assertTrue(projection.relations().stream().anyMatch(relation ->
                "order-sm".equals(relation.fromExternalId())
                        && "feature-1".equals(relation.toExternalId())
                        && "ownedBy".equals(relation.relation())));
        assertTrue(projection.relations().stream().anyMatch(relation ->
                "order-sm".equals(relation.fromExternalId())
                        && "page-1".equals(relation.toExternalId())
                        && "mappedTo".equals(relation.relation())));
        assertTrue(projection.relations().stream().anyMatch(relation ->
                "page-1".equals(relation.fromExternalId())
                        && "order-sm".equals(relation.toExternalId())
                        && "mappedTo".equals(relation.relation())));
    }

    @Test
    void shouldProjectBidirectionalPrerequisiteEdges() {
        Map<String, Object> content = sampleContent();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stories = new java.util.ArrayList<>((List<Map<String, Object>>) content.get("userStories"));
        stories.add(new java.util.LinkedHashMap<>(Map.of(
                "storyId", "story-2", "role", "用户", "action", "兑换积分",
                "benefit", "兑换商品", "description", "用户用积分兑换商品",
                "prerequisiteIds", List.of("story-1"), "pageIds", List.of())));
        content.put("userStories", stories);

        StructuredSourceProjection projection = template.project(context(), content);

        assertTrue(projection.relations().stream().anyMatch(relation ->
                "story-2".equals(relation.fromExternalId())
                        && "story-1".equals(relation.toExternalId())
                        && "dependsOn".equals(relation.relation())));
        assertTrue(projection.relations().stream().anyMatch(relation ->
                "story-1".equals(relation.fromExternalId())
                        && "story-2".equals(relation.toExternalId())
                        && "requiredBy".equals(relation.relation())));
    }

    @Test
    void shouldNotProjectInferredUsesFieldImplementsOrRefinesRelations() {
        StructuredSourceProjection projection = template.project(context(), sampleContent());

        List<String> relationTypes = projection.relations().stream()
                .map(relation -> relation.relation()).distinct().toList();
        assertTrue(!relationTypes.contains("usesField"), "must not infer usesField: " + relationTypes);
        assertTrue(!relationTypes.contains("implements"), "must not infer implements: " + relationTypes);
        assertTrue(!relationTypes.contains("refines"), "must not infer refines: " + relationTypes);
    }

    @Test
    void shouldProjectBidirectionalImpactDirectionForAllRelations() {
        StructuredSourceProjection projection = template.project(context(), sampleContent());

        assertTrue(projection.relations().stream()
                .allMatch(relation -> "both".equals(relation.impactDirection())));
    }

    @Test
    void shouldDedupeBidirectionalMappedToBetweenStoryAndPage() {
        StructuredSourceProjection projection = template.project(context(), sampleContent());

        long storyToPage = projection.relations().stream()
                .filter(relation -> "story-1".equals(relation.fromExternalId())
                        && "page-1".equals(relation.toExternalId())
                        && "mappedTo".equals(relation.relation()))
                .count();
        long pageToStory = projection.relations().stream()
                .filter(relation -> "page-1".equals(relation.fromExternalId())
                        && "story-1".equals(relation.toExternalId())
                        && "mappedTo".equals(relation.relation()))
                .count();
        assertEquals(1, storyToPage);
        assertEquals(1, pageToStory);
    }

    @Test
    void shouldRejectDanglingStoryPageReference() {
        Map<String, Object> content = sampleContent();
        @SuppressWarnings("unchecked")
        Map<String, Object> story = ((List<Map<String, Object>>) content.get("userStories")).get(0);
        story.put("pageIds", List.of("missing-page"));

        assertThrows(BizException.class, () -> template.project(context(), content));
    }

    @Test
    void shouldRejectUnsupportedNestedContentField() {
        Map<String, Object> content = sampleContent();
        @SuppressWarnings("unchecked")
        Map<String, Object> field = ((List<Map<String, Object>>) content.get("fields")).get(0);
        field.put("unknown", "value");

        assertThrows(BizException.class, () -> template.project(context(), content));
    }

    @Test
    void shouldRejectCrossTypeExternalIdCollisionBeforeProjection() {
        Map<String, Object> content = sampleContent();
        @SuppressWarnings("unchecked")
        Map<String, Object> feature = ((List<Map<String, Object>>) content.get("features")).get(0);
        feature.put("featureId", "story-1");

        assertThrows(BizException.class, () -> template.project(context(), content));
    }

    @Test
    void shouldRejectUnsupportedStateMachineTransitionField() {
        Map<String, Object> content = sampleContent();
        content.put("stateMachine", new java.util.LinkedHashMap<>(Map.of(
                "stateMachineId", "order-sm",
                "name", "订单状态机",
                "transitions", List.of(Map.of("from", "PENDING", "to", "DONE", "event", "完成",
                        "unexpected", "value")))));

        assertThrows(BizException.class, () -> template.project(context(), content));
    }

    @Test
    void shouldAcceptDocumentedPageAndFieldAliases() {
        Map<String, Object> content = sampleContent();
        Object pages = content.remove("systemPages");
        content.put("pages", pages);
        @SuppressWarnings("unchecked")
        Map<String, Object> page = ((List<Map<String, Object>>) pages).get(0);
        page.put("name", page.remove("pageName"));
        page.put("function", page.remove("pageFunction"));
        @SuppressWarnings("unchecked")
        Map<String, Object> field = ((List<Map<String, Object>>) content.get("fields")).get(0);
        field.put("dataType", field.remove("type"));

        assertEquals(5, template.project(context(), content).entities().size());
    }

    @Test
    void shouldProjectSupplementarySectionsWithoutAffectingStructuredEntities() {
        Map<String, Object> content = sampleContent();
        content.put("businessFlow", new java.util.LinkedHashMap<>(Map.of(
                "mainFlow", List.of("用户进入系统", "领取任务"),
                "altFlows", List.of("需人工审核的任务"),
                "exceptionFlows", List.of("积分余额不足"))));
        content.put("dependencySummary", List.of("战友系统用户中心", "消息通知服务"));
        content.put("nonFunctional", new java.util.LinkedHashMap<>(Map.of(
                "concurrency", "支持万人级并发", "performance", "P95 小于 500ms")));
        content.put("riskNotes", List.of("刷积分或薅羊毛风险"));

        StructuredSourceProjection projection = template.project(context(), content);

        // 六类结构化实体 5 个 + 1 个补充说明实体。
        assertEquals(6, projection.entities().size());
        assertTrue(projection.entities().stream().anyMatch(item ->
                "prd-overview".equals(item.externalId()) && "prdDoc".equals(item.externalType())));
        assertTrue(projection.entities().stream().anyMatch(item ->
                "prd-overview".equals(item.externalId()) && item.markdown().contains("业务流程说明")));
        // 补充字段不产生关系。
        assertTrue(projection.relations().stream().noneMatch(relation ->
                "prd-overview".equals(relation.fromExternalId()) || "prd-overview".equals(relation.toExternalId())));
    }

    @Test
    void shouldSkipSupplementaryEntityWhenNoSupplementaryFieldsPresent() {
        assertEquals(5, template.project(context(), sampleContent()).entities().size());
    }

    private StructuredSourcePublishContext context() {
        StructuredSourceScope scope = new StructuredSourceScope(101L, "points-prd", "upstream-a", "points-prd",
                "prd-20260817", "upstream-a:kb-points-prd:points-prd:prd-20260817");
        return new StructuredSourcePublishContext(101L, "points-prd", "upstream-a", "prd", "prd-20260817", scope);
    }

    private Map<String, Object> sampleContent() {
        return new java.util.LinkedHashMap<>(Map.of(
                "userStories", List.of(new java.util.LinkedHashMap<>(Map.of(
                        "storyId", "story-1", "role", "用户", "action", "领取积分任务",
                        "benefit", "获得积分", "description", "用户领取任务后获得积分",
                        "pageIds", List.of("page-1"), "prerequisiteIds", List.of()))),
                "features", List.of(new java.util.LinkedHashMap<>(Map.of(
                        "featureId", "feature-1", "name", "任务中心", "priority", "P0",
                        "description", "展示和领取任务", "pageIds", List.of("page-1"), "prerequisiteIds", List.of()))),
                "systemPages", List.of(new java.util.LinkedHashMap<>(Map.of(
                        "pageId", "page-1", "pageName", "任务中心", "pageFunction", "展示任务",
                        "featureIds", List.of("feature-1"), "storyIds", List.of("story-1")))),
                "fields", List.of(new java.util.LinkedHashMap<>(Map.of(
                        "name", "taskId", "displayName", "任务ID", "type", "string", "required", true))),
                "acceptanceCriteria", List.of(new java.util.LinkedHashMap<>(Map.of(
                        "text", "任务中心仅展示可领取任务", "relatedFeatureIds", List.of("feature-1"),
                        "relatedStoryIds", List.of("story-1"))))));
    }
}
