package com.airag.application.structuredsource.core;

import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.application.structuredsource.builtin.pointsprd.PointsPrdJsonTemplate;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.AsyncTaskRefVO;
import com.airag.infrastructure.entity.StructuredSourceGrantEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.infrastructure.repository.StructuredSourceGrantRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationItemRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 将真实 {@link PointsPrdJsonTemplate} 与通用发布编排器接起来，验证“大 JSON → 确定性投影 →
 * 声明图 manifest”整条链路：投影层（模板单测）与编排层（发布单测）各自成立，本测试守住两段之间的契约。
 */
@ExtendWith(MockitoExtension.class)
class PointsPrdJsonTemplatePublishIntegrationTest {

    @Mock
    private KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private RelationshipSourceUseCase relationshipSourceUseCase;
    @Mock
    private StructuredSourceGrantRepository grantRepository;
    @Mock
    private StructuredSourcePublicationIdempotencyService idempotencyService;
    @Mock
    private StructuredSourcePublicationRepository publicationRepository;
    @Mock
    private StructuredSourcePublicationItemRepository publicationItemRepository;

    @Test
    void shouldFlowRealPrdProjectionIntoManifestWithBidirectionalEdges() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.NEW, publication()));
        when(knowledgeItemWriteUseCase.createTextItem(any())).thenReturn(acceptedResult());
        when(pythonServiceGateway.syncRelationshipSource(any(), eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(Map.of("accepted", true, "unanchored_entities", 0));

        Map<String, Object> response = service().publish(command(sampleContent()));

        ArgumentCaptor<Map<String, Object>> manifestCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonServiceGateway).syncRelationshipSource(manifestCaptor.capture(), eq(false), any(RelationshipSyncRunContext.class));
        Map<String, Object> manifest = manifestCaptor.getValue();

        List<Map<String, Object>> entities = mapList(manifest.get("entities"));
        List<Map<String, Object>> relations = mapList(manifest.get("relations"));

        // 6 类输入投影出 5 个实体（story/feature/page/field/acceptance），无 stateMachine。
        assertEquals(5, entities.size());
        // 每类双向引用都去重后成对存在：4 组 × 2 = 8 条。
        assertEquals(8, relations.size());

        // 显式引用的双向补齐：mappedTo / constrainedBy 同义双向。
        assertTrue(hasRelation(relations, "story-1", "page-1", "mappedTo"), "story→page mappedTo 缺失");
        assertTrue(hasRelation(relations, "page-1", "story-1", "mappedTo"), "page→story mappedTo 反向边缺失");
        assertTrue(hasRelation(relations, "story-1", "acceptance-01", "constrainedBy"), "story→acceptance 缺失");
        assertTrue(hasRelation(relations, "acceptance-01", "story-1", "constrainedBy"), "acceptance→story 反向边缺失");

        // 实体 sourceRef 由服务端 scope 统一派生，含 kbCode 而非 kbId。
        for (Map<String, Object> entity : entities) {
            assertTrue(String.valueOf(entity.get("sourceRef")).startsWith("upstream-a:kb-points-prd:points-prd:prd-20260817:"),
                    "实体 sourceRef 未按 scope 派生: " + entity.get("sourceRef"));
        }

        assertEquals(5, ((Number) response.get("entityCount")).intValue());
        assertEquals("partial", response.get("publicationStatus"));
        assertEquals("accepted", response.get("bodyStatus"));
        assertEquals("synced", response.get("relationshipStatus"));
        assertEquals("synced", response.get("anchorStatus"));
    }

    @Test
    void shouldFlowOwnsOwnedByDirectionIntoManifest() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.NEW, publication()));
        when(knowledgeItemWriteUseCase.createTextItem(any())).thenReturn(acceptedResult());
        when(pythonServiceGateway.syncRelationshipSource(any(), eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(Map.of("accepted", true, "unanchored_entities", 0));

        Map<String, Object> content = sampleContent();
        content.put("stateMachine", new LinkedHashMap<>(Map.of(
                "stateMachineId", "order-sm", "name", "订单状态机",
                "mermaidCode", "stateDiagram-v2", "transitions", List.of(),
                "relatedFeatureIds", List.of("feature-1"), "relatedPageIds", List.of("page-1"))));

        service().publish(command(content));

        ArgumentCaptor<Map<String, Object>> manifestCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonServiceGateway).syncRelationshipSource(manifestCaptor.capture(), eq(false), any(RelationshipSyncRunContext.class));
        List<Map<String, Object>> relations = mapList(manifestCaptor.getValue().get("relations"));

        // 语义“状态机属于功能”：feature owns stateMachine，stateMachine ownedBy feature。
        assertTrue(hasRelation(relations, "feature-1", "order-sm", "owns"), "feature→stateMachine owns 缺失或方向反");
        assertTrue(hasRelation(relations, "order-sm", "feature-1", "ownedBy"), "stateMachine→feature ownedBy 缺失或方向反");
    }

    @Test
    void shouldProjectPrerequisiteBidirectionalEdgeIntoManifest() {
        when(grantRepository.findEnabled(any(), any(), any(), any(), any(), any())).thenReturn(grant());
        when(idempotencyService.claim(any(), anyString())).thenReturn(claim(
                StructuredSourcePublicationRepository.ClaimStatus.NEW, publication()));
        when(knowledgeItemWriteUseCase.createTextItem(any())).thenReturn(acceptedResult());
        when(pythonServiceGateway.syncRelationshipSource(any(), eq(false), any(RelationshipSyncRunContext.class)))
                .thenReturn(Map.of("accepted", true, "unanchored_entities", 0));

        Map<String, Object> content = sampleContent();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stories = new java.util.ArrayList<>((List<Map<String, Object>>) content.get("userStories"));
        stories.add(new LinkedHashMap<>(Map.of(
                "storyId", "story-2", "role", "用户", "action", "兑换积分",
                "benefit", "兑换商品", "description", "用户用积分兑换商品",
                "prerequisiteIds", List.of("story-1"), "pageIds", List.of())));
        content.put("userStories", stories);

        service().publish(command(content));

        ArgumentCaptor<Map<String, Object>> manifestCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonServiceGateway).syncRelationshipSource(manifestCaptor.capture(), eq(false), any(RelationshipSyncRunContext.class));
        List<Map<String, Object>> relations = mapList(manifestCaptor.getValue().get("relations"));

        assertTrue(hasRelation(relations, "story-2", "story-1", "dependsOn"), "story-2→story-1 dependsOn 缺失");
        assertTrue(hasRelation(relations, "story-1", "story-2", "requiredBy"), "story-1→story-2 requiredBy 反向边缺失");
    }

    private StructuredSourcePublishUseCase service() {
        return new StructuredSourcePublishUseCase(grantRepository,
                new StructuredSourceTemplateRegistry(List.of(new PointsPrdJsonTemplate())),
                new StructuredSourceScopeRefFactory(), new StructuredSourceItemAssembler(),
                knowledgeItemWriteUseCase, pythonServiceGateway, relationshipSourceUseCase,
                idempotencyService, publicationRepository, publicationItemRepository);
    }

    private StructuredSourceGrantEntity grant() {
        StructuredSourceGrantEntity grant = new StructuredSourceGrantEntity();
        grant.setSystemId("upstream-a");
        grant.setSourceType("prd");
        grant.setKbCode("points-prd");
        grant.setTemplateId("points-prd-json");
        grant.setTemplateVersion("1");
        grant.setInputFormat("application/json");
        grant.setSourceNamespace("points-prd");
        grant.setSourceRefPrefix("");
        grant.setEnabled(true);
        return grant;
    }

    private StructuredSourcePublishCommand command(Map<String, Object> content) {
        StructuredSourcePublishCommand command = new StructuredSourcePublishCommand();
        command.setKbId(101L);
        command.setKbCode("points-prd");
        command.setSourceSystemId("upstream-a");
        command.setSourceType("prd");
        command.setSourceRef("prd-20260817");
        command.setTemplateId("points-prd-json");
        command.setTemplateVersion("1");
        command.setInputFormat("application/json");
        command.setIdempotencyKey("request-1");
        command.setContent(content);
        return command;
    }

    private Map<String, Object> sampleContent() {
        return new LinkedHashMap<>(Map.of(
                "userStories", List.of(new LinkedHashMap<>(Map.of(
                        "storyId", "story-1", "role", "用户", "action", "领取积分任务",
                        "benefit", "获得积分", "description", "用户领取任务后获得积分",
                        "pageIds", List.of("page-1"), "prerequisiteIds", List.of()))),
                "features", List.of(new LinkedHashMap<>(Map.of(
                        "featureId", "feature-1", "name", "任务中心", "priority", "P0",
                        "description", "展示和领取任务", "pageIds", List.of("page-1"), "prerequisiteIds", List.of()))),
                "systemPages", List.of(new LinkedHashMap<>(Map.of(
                        "pageId", "page-1", "pageName", "任务中心", "pageFunction", "展示任务",
                        "featureIds", List.of("feature-1"), "storyIds", List.of("story-1")))),
                "fields", List.of(new LinkedHashMap<>(Map.of(
                        "name", "taskId", "displayName", "任务ID", "type", "string", "required", true))),
                "acceptanceCriteria", List.of(new LinkedHashMap<>(Map.of(
                        "text", "任务中心仅展示可领取任务", "relatedFeatureIds", List.of("feature-1"),
                        "relatedStoryIds", List.of("story-1"))))));
    }

    private boolean hasRelation(List<Map<String, Object>> relations, String from, String to, String relation) {
        return relations.stream().anyMatch(r ->
                from.equals(r.get("fromExternalId"))
                        && to.equals(r.get("toExternalId"))
                        && relation.equals(r.get("relation")));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapList(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private StructuredSourcePublicationEntity publication() {
        StructuredSourcePublicationEntity publication = new StructuredSourcePublicationEntity();
        publication.setId(501L);
        publication.setPublicationStatus("processing");
        return publication;
    }

    private StructuredSourcePublicationRepository.ClaimResult claim(
            StructuredSourcePublicationRepository.ClaimStatus status, StructuredSourcePublicationEntity publication) {
        return new StructuredSourcePublicationRepository.ClaimResult(status, publication);
    }

    private AsyncOperationResultVO acceptedResult() {
        AsyncTaskRefVO task = new AsyncTaskRefVO();
        task.setTaskCode("structured-task-1");
        task.setTaskStatus("pending");
        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setResourceId(901L);
        result.setTask(task);
        return result;
    }
}
