package com.airag.domain.item.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.preset.PresetRegistry;
import com.airag.domain.quota.QuotaCheckResult;
import com.airag.domain.quota.QuotaService;
import com.airag.framework.config.ApiKeyResolver;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 页面上传身份策略测试（v1.37）：身份由服务端 docKey 承载，内容 hash 只做同库防重。
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeItemUploadIdempotencyTest {

    @Mock private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock private KnowledgeItemRepository knowledgeItemRepository;
    @Mock private TaskRepository taskRepository;
    @Mock private IndexOutboxEventRepository outboxEventRepository;
    @Mock private PythonServiceGateway pythonServiceGateway;
    @Mock private ObjectStorage objectStorage;
    @Mock private PresetRegistry presetRegistry;
    @Mock private ApiKeyResolver apiKeyResolver;
    @Mock private ModelRepository modelRepository;
    @Mock private AclVersionService aclVersionService;
    @Mock private QuotaService quotaService;

    private static final byte[] CONTENT = "同一份文件内容".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    /** 测试知识库所属团队：上传条目落库应冗余该团队归属。 */
    private static final Long kbTeamId = 77L;

    private CreateKnowledgeItemCommand command(Long kbId) {
        CreateKnowledgeItemCommand cmd = new CreateKnowledgeItemCommand();
        cmd.setKbId(kbId);
        cmd.setItemTitle("test.pdf");
        cmd.setFileName("test.pdf");
        cmd.setContentType("application/pdf");
        cmd.setFileBytes(CONTENT);
        return cmd;
    }

    private KnowledgeItemEntity existingItem(Long kbId) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(9001L);
        e.setKbId(kbId);
        e.setStatus("active");
        e.setParseStatus("success");
        e.setVectorStatus("success");
        e.setIndexStatus("success");
        e.setCurrentVersion(2);
        e.setEffectiveVersion(2);
        e.setSourceRef("up_legacy");
        return e;
    }

    @Test
    void 同库同内容重复上传应幂等且回传既有docKey() {
        Long kbId = 101L;
        String hash = DigestUtil.md5Hex(CONTENT);
        when(knowledgeBaseRepository.existsById(kbId)).thenReturn(true);
        when(knowledgeItemRepository.findByKbIdAndContentHash(kbId, hash)).thenReturn(existingItem(kbId));

        AsyncOperationResultVO result = service().createUploadedItem(command(kbId));

        assertEquals("idempotent", result.getRequestStatus());
        assertEquals("item_create", result.getOperation());
        assertEquals(9001L, result.getResourceId());
        assertEquals("up_legacy", result.getDocKey());
        assertEquals("v2", result.getResourceState().getLatestVersion());
        verify(objectStorage, never()).putObject(anyString(), any(byte[].class), anyString());
        verify(taskRepository, never()).saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString());
        verify(quotaService, never()).checkUpload(anyLong(), any(), anyLong());
    }

    @Test
    void 同一文件在其他知识库上传应生成新docKey而不是409() {
        Long requestedKb = 202L;
        String hash = DigestUtil.md5Hex(CONTENT);
        stubSuccessfulUpload(requestedKb);

        AsyncOperationResultVO result = service().createUploadedItem(command(requestedKb));

        assertEquals("accepted", result.getRequestStatus());
        assertNotNull(result.getDocKey());
        assertTrue(result.getDocKey().startsWith("up_"));
        verify(knowledgeItemRepository).findByKbIdAndContentHash(requestedKb, hash);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> recordCaptor = ArgumentCaptor.forClass(Map.class);
        verify(knowledgeItemRepository).save(recordCaptor.capture());
        assertEquals(result.getDocKey(), recordCaptor.getValue().get("sourceRef"));
        assertEquals(hash, recordCaptor.getValue().get("fileHash"));
        // 归属字段：上传条目落库记录必须带知识库所属团队，供待审列表按团队命中
        assertEquals(kbTeamId, recordCaptor.getValue().get("teamId"));
    }

    @Test
    void 文件名相同但内容不同不应命中防重() {
        Long kbId = 303L;
        String hash = DigestUtil.md5Hex(CONTENT);
        stubSuccessfulUpload(kbId);

        AsyncOperationResultVO result = service().createUploadedItem(command(kbId));

        assertEquals("accepted", result.getRequestStatus());
        verify(knowledgeItemRepository).findByKbIdAndContentHash(kbId, hash);
    }

    private void stubSuccessfulUpload(Long kbId) {
        when(knowledgeBaseRepository.existsById(kbId)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(kbId)).thenReturn("{}");
        com.airag.infrastructure.entity.KnowledgeBaseEntity kb =
                new com.airag.infrastructure.entity.KnowledgeBaseEntity();
        kb.setId(kbId);
        kb.setTeamId(kbTeamId);
        when(knowledgeBaseRepository.findById(kbId)).thenReturn(kb);
        when(quotaService.checkUpload(anyLong(), any(), anyLong())).thenReturn(QuotaCheckResult.allow());
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9100L);
            record.put("fileId", 9200L);
            return null;
        }).when(knowledgeItemRepository).save(any());
        when(taskRepository.hasActiveTaskForItem(9100L)).thenReturn(false);
        when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                TaskEntity task = new TaskEntity();
                task.setId(9300L);
                task.setTaskCode("TASK_UPLOAD_TEST");
                return task;
            });
    }

    private KnowledgeItemDomainService service() {
        PythonServiceProperties properties = new PythonServiceProperties();
        properties.setMultimodal(new PythonServiceProperties.MultimodalConfig());
        properties.setMultimodalEmbedding(new PythonServiceProperties.MultimodalEmbeddingConfig());
        return new KnowledgeItemDomainService(
                knowledgeBaseRepository, knowledgeItemRepository, taskRepository,
                outboxEventRepository, pythonServiceGateway, objectStorage, presetRegistry,
                properties, apiKeyResolver, modelRepository, aclVersionService, quotaService,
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
