package com.airag.domain.item.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.preset.PresetRegistry;
import com.airag.domain.quota.QuotaCheckResult;
import com.airag.domain.quota.QuotaService;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ModelRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 大文件流式上传：魔数只读文件头、流式落对象存储、不整份进入 JVM 堆。 */
@ExtendWith(MockitoExtension.class)
class LargeFileStreamingUploadTest {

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

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    void validateHeader只读取文件头且不把大文件读入堆() throws Exception {
        FileSecurityValidator validator = new FileSecurityValidator(mock(ClamAvVirusScanner.class));
        setField(validator, "allowedExtensionsConfig", "pdf,docx,txt");
        setField(validator, "magicNumberCheckEnabled", true);
        setField(validator, "virusScanEnabled", false);
        setField(validator, "maxFilenameLength", 255);

        byte[] head = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        long totalSize = 200L * 1024 * 1024;
        // 模拟 200MB 流：一旦读取超过 64 字节就抛错，证明校验没有读全文
        final long[] consumed = {0};
        InputStream limited = new InputStream() {
            private final ByteArrayInputStream delegate = new ByteArrayInputStream(head);
            @Override
            public int read() {
                if (consumed[0] >= 64) {
                    throw new IllegalStateException("read beyond header");
                }
                int b = delegate.read();
                if (b >= 0) {
                    consumed[0]++;
                }
                return b;
            }
        };

        validator.validateHeader("large.pdf", "application/pdf", () -> limited, totalSize);
        assertEquals(head.length, consumed[0]);

        BizException ex = assertThrows(BizException.class, () ->
            validator.validateHeader("wrong.pdf", "application/pdf",
                () -> new ByteArrayInputStream("NOT_A_PDF".getBytes(StandardCharsets.US_ASCII)), totalSize));
        assertEquals(ErrorCodes.FILE_TYPE_MISMATCH, ex.getCode());
    }

    @Test
    void 流式上传应走InputStream重载而非byte数组() {
        Long kbId = 101L;
        byte[] content = "%PDF-1.7\nstreaming content".getBytes(StandardCharsets.US_ASCII);
        CreateKnowledgeItemCommand cmd = new CreateKnowledgeItemCommand();
        cmd.setKbId(kbId);
        cmd.setItemTitle("large.pdf");
        cmd.setFileName("large.pdf");
        cmd.setContentType("application/pdf");
        cmd.setFileSize(content.length);
        cmd.setFileStreamSupplier(() -> new ByteArrayInputStream(content));

        when(knowledgeBaseRepository.existsById(kbId)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(kbId)).thenReturn("{}");
        com.airag.infrastructure.entity.KnowledgeBaseEntity kb =
            new com.airag.infrastructure.entity.KnowledgeBaseEntity();
        kb.setId(kbId);
        kb.setTeamId(1L);
        when(knowledgeBaseRepository.findById(kbId)).thenReturn(kb);
        when(knowledgeItemRepository.findByKbIdAndContentHash(eq(kbId), anyString())).thenReturn(null);
        lenient().when(quotaService.checkUpload(anyLong(), any(), anyLong()))
            .thenReturn(QuotaCheckResult.of(true, Map.of()));
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> record = invocation.getArgument(0);
            record.put("itemId", 9100L);
            record.put("fileId", 9200L);
            return null;
        }).when(knowledgeItemRepository).save(any());
        when(taskRepository.hasActiveTaskForItem(9100L)).thenReturn(false);
        lenient().when(taskRepository.saveTask(anyString(), any(), any(), anyLong(), any(), anyString(), anyString()))
            .thenAnswer(invocation -> {
                com.airag.infrastructure.entity.TaskEntity task = new com.airag.infrastructure.entity.TaskEntity();
                task.setId(9300L);
                task.setTaskCode("TASK_STREAMING_UPLOAD");
                return task;
            });

        AsyncOperationResultVO result = service().createUploadedItem(cmd);

        assertEquals("accepted", result.getRequestStatus());
        ArgumentCaptor<InputStream> streamCaptor = ArgumentCaptor.forClass(InputStream.class);
        verify(objectStorage).putObject(anyString(), streamCaptor.capture(), eq((long) content.length), eq("application/pdf"));
        verify(objectStorage, never()).putObject(anyString(), any(byte[].class), anyString());
        try (InputStream in = streamCaptor.getValue()) {
            assertEquals(new String(content, StandardCharsets.US_ASCII),
                new String(in.readAllBytes(), StandardCharsets.US_ASCII));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        verify(knowledgeItemRepository).save(any(java.util.Map.class));
    }

    private KnowledgeItemDomainService service() {
        com.airag.domain.review.TeamReviewPolicyService reviewPolicy =
            mock(com.airag.domain.review.TeamReviewPolicyService.class);
        lenient().when(reviewPolicy.resolveInitialStatus(any()))
            .thenReturn(new com.airag.domain.review.TeamReviewPolicyService.InitialStatus("published", false, null));
        lenient().when(reviewPolicy.resolveInitialStatus(any(), any()))
            .thenReturn(new com.airag.domain.review.TeamReviewPolicyService.InitialStatus("published", false, null));
        return new KnowledgeItemDomainService(
            knowledgeBaseRepository, knowledgeItemRepository, taskRepository,
            outboxEventRepository, pythonServiceGateway, objectStorage, presetRegistry,
            apiKeyResolver, modelRepository, aclVersionService, quotaService,
            reviewPolicy, mock(com.airag.infrastructure.repository.ReviewAuditRepository.class));
    }
}
