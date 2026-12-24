package com.airag.domain.item.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.item.dto.UpdateKnowledgeItemCommand;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.quota.QuotaService;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.domain.preset.PresetRegistry;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ModelRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeItemDomainServiceSourceRefTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private IndexOutboxEventRepository outboxEventRepository;
    @Mock
    private PythonServiceGateway pythonServiceGateway;
    @Mock
    private ObjectStorage objectStorage;
    @Mock
    private PresetRegistry presetRegistry;
    @Mock
    private PythonServiceProperties pythonServiceProperties;
    @Mock
    private ApiKeyResolver apiKeyResolver;
    @Mock
    private ModelRepository modelRepository;
    @Mock
    private AclVersionService aclVersionService;
    @Mock
    private QuotaService quotaService;

    @Test
    void shouldRejectTextItemForMissingKnowledgeBaseBeforeWritingOrScheduling() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(404L);
        command.setItemTitle("不存在知识库的文本");
        command.setContent("不应落库");

        when(knowledgeBaseRepository.existsById(404L)).thenReturn(false);

        assertThrows(com.airag.common.exception.BizException.class,
                () -> service().createTextItem(command));

        verify(knowledgeItemRepository, never()).createTextItem(any());
        verify(taskRepository, never()).saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString());
        verify(outboxEventRepository, never()).insertEvent(anyString(), anyLong(), anyString(), anyString());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldTreatUnchangedSourceReferenceAsIdempotentWithoutSchedulingAnotherTask() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(101L);
        command.setItemTitle("story-3");
        command.setContent("积分任务正文");
        command.setSourceType("api_push");
        command.setSourceRef("points-prd:test_neo:story-3");

        KnowledgeItemEntity existing = new KnowledgeItemEntity();
        existing.setId(9001L);
        existing.setCurrentVersion(2);
        existing.setEffectiveVersion(1);
        existing.setStatus("active");
        existing.setParseStatus("success");
        existing.setVectorStatus("success");
        existing.setIndexStatus("success");
        existing.setExtAttrs("{\"contentHash\":\"" + cn.hutool.crypto.digest.DigestUtil.md5Hex(command.getContent()) + "\"}");
        when(knowledgeBaseRepository.existsById(101L)).thenReturn(true);
        when(knowledgeItemRepository.findByKbIdSourceTypeAndSourceRef(
                101L, "api_push", command.getSourceRef())).thenReturn(existing);

        com.airag.domain.item.vo.AsyncOperationResultVO result = service().createTextItem(command);

        assertEquals("idempotent", result.getRequestStatus());
        assertEquals("item_create", result.getOperation());
        assertEquals(9001L, result.getResourceId());
        assertEquals("v2", result.getResourceState().getLatestVersion());
        assertEquals("v1", result.getResourceState().getEffectiveVersion());
        verify(objectStorage, never()).putObject(anyString(), any(), anyString());
        verify(knowledgeItemRepository, never()).createTextItem(any());
        verify(taskRepository, never()).saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString());
        verify(outboxEventRepository, never()).insertEvent(anyString(), anyLong(), anyString(), anyString());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldKeepTextSourceRefInParseTaskPayload() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(101L);
        command.setItemTitle("story-3");
        command.setContent("积分任务正文");
        command.setKnowledgeType("document");
        command.setSourceType("api_push");
        command.setSourceRef("points-prd:test_neo:story-3");

        when(knowledgeBaseRepository.existsById(101L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        // 归属权威：知识库所属团队随任务 payload 下发，Python 入库据此写 chunk.team_id 与索引 payload
        when(knowledgeBaseRepository.findById(101L)).thenReturn(kbWithTeam(101L, 42L));
        doAnswer(invocation -> {
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9001L);
            return null;
        }).when(knowledgeItemRepository).createTextItem(any());
        TaskEntity task = new TaskEntity();
        task.setTaskCode("TASK_ITEM_9001_TEST");
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
                .thenReturn(task);

        service().createTextItem(command);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskRepository).saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), payloadCaptor.capture());
        assertEquals("points-prd:test_neo:story-3", JSONUtil.parseObj(payloadCaptor.getValue()).getStr("sourceRef"));
        assertEquals(42L, JSONUtil.parseObj(payloadCaptor.getValue()).getLong("teamId"));
    }

    @Test
    void shouldDeferImmediateWorkerNotificationWhileKeepingTheOutboxEvent() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(101L);
        command.setItemTitle("受控编排正文");
        command.setContent("应在状态映射持久化后再唤醒任务");
        command.setKnowledgeType("document");
        command.setSourceType("api_push");
        command.setSourceRef("structured:source:entity-1");
        command.setDeferTaskNotification(true);

        when(knowledgeBaseRepository.existsById(101L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        doAnswer(invocation -> {
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9002L);
            return null;
        }).when(knowledgeItemRepository).createTextItem(any());
        TaskEntity task = new TaskEntity();
        task.setTaskCode("TASK_ITEM_9002_TEST");
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
                .thenReturn(task);

        service().createTextItem(command);

        verify(outboxEventRepository).insertEvent(anyString(), anyLong(), anyString(), anyString());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldKeepExistingItemSourceRefInReindexTaskPayload() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(9001L);
        item.setKbId(101L);
        item.setSourceRef("points-prd:test_neo:story-3");
        when(knowledgeItemRepository.findById(9001L)).thenReturn(item);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        TaskEntity task = new TaskEntity();
        task.setTaskCode("reindex-9001-test");
        when(taskRepository.createReindexTask(anyLong(), any(), anyLong(), anyString(), anyString()))
                .thenReturn(task);

        service().reindex(9001L);

        verify(taskRepository).createReindexTask(
                9001L, null, 101L, "{}", "points-prd:test_neo:story-3");
    }

    @Test
    void shouldNotSwitchVersionWhenReindexOrIntermediateTasksReportSuccess() {
        TaskEntity reindexTask = task("reindex-9001", TaskType.REINDEX, "{\"targetVersion\":\"v-next\"}");
        when(taskRepository.updateTaskResult("reindex-9001", TaskStatus.SUCCESS, Map.of())).thenReturn(reindexTask);

        TaskCallbackCommand reindexCallback = new TaskCallbackCommand();
        reindexCallback.setTaskCode("reindex-9001");
        reindexCallback.setTaskStatus("success");
        reindexCallback.setDetail(Map.of());

        service().acceptTaskCallback(reindexCallback);

        verify(knowledgeItemRepository, never()).updateVersion(anyLong(), anyInt(), anyInt());
        verify(knowledgeItemRepository, never()).saveVersion(anyLong(), anyString(), any(), anyString());
    }

    @Test
    void shouldSwitchVersionOnlyWhenIndexTaskReportsSuccess() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(9001L);
        item.setCurrentVersion(2);
        when(knowledgeItemRepository.findById(9001L)).thenReturn(item);

        TaskEntity indexTask = task("reindex-9001-index", TaskType.INDEX, "{\"targetVersion\":\"v-next\"}");
        when(taskRepository.updateTaskResult("reindex-9001-index", TaskStatus.SUCCESS, Map.of())).thenReturn(indexTask);

        TaskCallbackCommand indexCallback = new TaskCallbackCommand();
        indexCallback.setTaskCode("reindex-9001-index");
        indexCallback.setTaskStatus("success");
        indexCallback.setDetail(Map.of());

        service().acceptTaskCallback(indexCallback);

        verify(knowledgeItemRepository).updateVersion(9001L, 3, 3);
        verify(knowledgeItemRepository).saveVersion(
                org.mockito.ArgumentMatchers.eq(9001L), org.mockito.ArgumentMatchers.eq("v3"),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("index targetVersion=v-next"),
                org.mockito.ArgumentMatchers.nullable(String.class), org.mockito.ArgumentMatchers.nullable(String.class));
    }

    @Test
    void shouldCreateIncrementingVersionsForConsecutiveFileReplacements() {
        KnowledgeItemEntity versionTwoItem = item(9001L, 101L, 2);
        KnowledgeItemEntity versionThreeItem = item(9001L, 101L, 3);
        when(knowledgeItemRepository.findById(9001L))
                .thenReturn(versionTwoItem, versionTwoItem, versionThreeItem, versionThreeItem);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        TaskEntity task = new TaskEntity();
        task.setTaskCode("TASK_ITEM_9001_TEST");
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
                .thenReturn(task);

        service().updateItem(9001L, fileReplacement("first.md", "first content"));
        service().updateItem(9001L, fileReplacement("second.md", "second content"));

        verify(knowledgeItemRepository).updateVersion(9001L, 3, 3);
        verify(knowledgeItemRepository).updateVersion(9001L, 4, 4);
        verify(knowledgeItemRepository).saveVersion(
                org.mockito.ArgumentMatchers.eq(9001L), org.mockito.ArgumentMatchers.eq("v3"),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("文件替换更新"),
                org.mockito.ArgumentMatchers.nullable(String.class), org.mockito.ArgumentMatchers.nullable(String.class));
        verify(knowledgeItemRepository).saveVersion(
                org.mockito.ArgumentMatchers.eq(9001L), org.mockito.ArgumentMatchers.eq("v4"),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("文件替换更新"),
                org.mockito.ArgumentMatchers.nullable(String.class), org.mockito.ArgumentMatchers.nullable(String.class));
    }

    @Test
    void shouldRejectMissingItemReindexBeforeCreatingTasksOrSendingWorkerNotification() {
        when(knowledgeItemRepository.findById(404L)).thenReturn(null);

        assertThrows(com.airag.common.exception.BizException.class, () -> service().reindex(404L));

        verify(taskRepository, never()).createReindexTask(anyLong(), any(), anyLong(), anyString(), anyString());
        verify(outboxEventRepository, never()).insertEvent(anyString(), anyLong(), anyString(), anyString());
        verify(pythonServiceGateway, never()).notifyTask(anyString());
    }

    @Test
    void shouldAllowReindexWhenOutboxWriteFailsAndStillNotifyWorker() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(9001L);
        item.setKbId(101L);
        item.setSourceRef("points-prd:test_neo:story-3");
        when(knowledgeItemRepository.findById(9001L)).thenReturn(item);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        TaskEntity task = new TaskEntity();
        task.setId(701L);
        task.setTaskCode("reindex-9001-test");
        task.setTaskType(TaskType.REINDEX);
        task.setTaskStatus(TaskStatus.PENDING);
        when(taskRepository.createReindexTask(anyLong(), any(), anyLong(), anyString(), anyString())).thenReturn(task);
        org.mockito.Mockito.doThrow(new RuntimeException("outbox 暂时不可用"))
                .when(outboxEventRepository).insertEvent(anyString(), anyLong(), anyString(), anyString());

        com.airag.domain.item.vo.AsyncOperationResultVO result = service().reindex(9001L);

        assertEquals("accepted", result.getRequestStatus());
        assertEquals("reindex", result.getOperation());
        assertEquals("reindex-9001-test", result.getTask().getTaskCode());
        verify(pythonServiceGateway).notifyTask("reindex-9001-test");
    }

    @Test
    void shouldNotSwitchVersionWhenTaskCallbackIsFailedOrCancelled() {
        TaskEntity failedTask = task("index-failed", TaskType.INDEX, "{\"targetVersion\":\"v-next\"}");
        when(taskRepository.updateTaskResult("index-failed", TaskStatus.FAILED, Map.of("reason", "模型不可用")))
                .thenReturn(failedTask);
        TaskCallbackCommand failed = new TaskCallbackCommand();
        failed.setTaskCode("index-failed");
        failed.setTaskStatus("failed");
        failed.setDetail(Map.of("reason", "模型不可用"));

        service().acceptTaskCallback(failed);

        verify(knowledgeItemRepository, never()).updateVersion(anyLong(), anyInt(), anyInt());
        verify(knowledgeItemRepository, never()).saveVersion(anyLong(), anyString(), any(), anyString());
    }

    private TaskEntity task(String taskCode, TaskType taskType, String payload) {
        TaskEntity task = new TaskEntity();
        task.setTaskCode(taskCode);
        task.setTaskType(taskType);
        task.setTaskStatus(TaskStatus.SUCCESS);
        task.setItemId(9001L);
        task.setPayload(payload);
        return task;
    }

    private com.airag.infrastructure.entity.KnowledgeBaseEntity kbWithTeam(Long kbId, Long teamId) {
        com.airag.infrastructure.entity.KnowledgeBaseEntity kb =
                new com.airag.infrastructure.entity.KnowledgeBaseEntity();
        kb.setId(kbId);
        kb.setTeamId(teamId);
        return kb;
    }

    private KnowledgeItemEntity item(Long itemId, Long kbId, Integer currentVersion) {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(itemId);
        item.setKbId(kbId);
        item.setCurrentVersion(currentVersion);
        item.setKnowledgeType("document");
        return item;
    }

    private UpdateKnowledgeItemCommand fileReplacement(String fileName, String content) {
        UpdateKnowledgeItemCommand command = new UpdateKnowledgeItemCommand();
        command.setFileName(fileName);
        command.setFileBytes(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        command.setContentType("text/markdown");
        return command;
    }

    @Test
    void shouldPersistCreatorFromSaTokenStringLoginIdWhenCreatingTextItem() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(101L);
        command.setItemTitle("归属回归-字符串登录ID");
        command.setContent("正文");
        command.setKnowledgeType("document");
        command.setSourceType("api_push");
        command.setSourceRef("e2e:string-login-id");

        when(knowledgeBaseRepository.existsById(101L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        when(knowledgeBaseRepository.findById(101L)).thenReturn(kbWithTeam(101L, 42L));
        doAnswer(invocation -> {
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9002L);
            return null;
        }).when(knowledgeItemRepository).createTextItem(any());
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
                .thenReturn(new TaskEntity());

        // Sa-Token 登录 ID 经 Redis 反序列化后为字符串；修复前 resolveCurrentUserId 仅接受 Number，会漏写 createdBy
        try (org.mockito.MockedStatic<cn.dev33.satoken.stp.StpUtil> stp =
                     org.mockito.Mockito.mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            stp.when(cn.dev33.satoken.stp.StpUtil::checkLogin).thenAnswer(i -> null);
            stp.when(cn.dev33.satoken.stp.StpUtil::getLoginId).thenReturn("2133764264681406465");

            service().createTextItem(command);
        }

        ArgumentCaptor<Map<String, Object>> recordCaptor = ArgumentCaptor.forClass(Map.class);
        verify(knowledgeItemRepository).createTextItem(recordCaptor.capture());
        assertEquals(2133764264681406465L, recordCaptor.getValue().get("createdBy"));
        assertEquals(42L, recordCaptor.getValue().get("teamId"));
    }

    @Test
    void shouldPreferCurrentIdentityProviderOverSaTokenWhenResolvingCreator() {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(101L);
        command.setItemTitle("归属回归-身份提供器优先");
        command.setContent("正文");
        command.setKnowledgeType("document");
        command.setSourceType("api_push");
        command.setSourceRef("e2e:identity-first");

        when(knowledgeBaseRepository.existsById(101L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(101L)).thenReturn("{}");
        when(knowledgeBaseRepository.findById(101L)).thenReturn(kbWithTeam(101L, 42L));
        doAnswer(invocation -> {
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9003L);
            return null;
        }).when(knowledgeItemRepository).createTextItem(any());
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
                .thenReturn(new TaskEntity());

        KnowledgeItemDomainService svc = service();
        com.airag.common.auth.CurrentIdentityProvider provider =
                org.mockito.Mockito.mock(com.airag.common.auth.CurrentIdentityProvider.class);
        when(provider.getCurrentUserId()).thenReturn(777L);
        svc.setCurrentIdentityProvider(provider);

        svc.createTextItem(command);

        ArgumentCaptor<Map<String, Object>> recordCaptor = ArgumentCaptor.forClass(Map.class);
        verify(knowledgeItemRepository).createTextItem(recordCaptor.capture());
        assertEquals(777L, recordCaptor.getValue().get("createdBy"));
    }

    private KnowledgeItemDomainService service() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setMultimodal(new PythonServiceProperties.MultimodalConfig());
        properties.setMultimodalEmbedding(new PythonServiceProperties.MultimodalEmbeddingConfig());
        return new KnowledgeItemDomainService(
                knowledgeBaseRepository,
                knowledgeItemRepository,
                taskRepository,
                outboxEventRepository,
                pythonServiceGateway,
                objectStorage,
                presetRegistry,
                properties,
                apiKeyResolver,
                modelRepository,
                aclVersionService,
                quotaService,
                reviewPolicyServiceWithDefaultStatus(),
                org.mockito.Mockito.mock(com.airag.infrastructure.repository.ReviewAuditRepository.class));
    }
    /** 既有测试缺口：审批服务 mock 未 stub 初始态会导致 resolveReviewStatus NPE。 */
    private static com.airag.domain.review.TeamReviewPolicyService reviewPolicyServiceWithDefaultStatus() {
        com.airag.domain.review.TeamReviewPolicyService service =
                org.mockito.Mockito.mock(com.airag.domain.review.TeamReviewPolicyService.class);
        org.mockito.Mockito.lenient().when(service.resolveInitialStatus(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.airag.domain.review.TeamReviewPolicyService.InitialStatus("published", false, null));
        org.mockito.Mockito.lenient().when(service.resolveInitialStatus(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.airag.domain.review.TeamReviewPolicyService.InitialStatus("published", false, null));
        return service;
    }

}
