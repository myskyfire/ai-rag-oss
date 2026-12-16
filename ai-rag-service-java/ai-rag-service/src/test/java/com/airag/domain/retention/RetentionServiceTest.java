package com.airag.domain.retention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import tools.jackson.databind.ObjectMapper;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RetentionService} 单元测试（能力 3）。
 *
 * <p>重点覆盖三类最容易出错的边界：</p>
 * <ol>
 *   <li>开关关闭时必须<b>完全不动数据</b>（连查询都不该发生）。</li>
 *   <li>未配置保留期的知识库<b>一律不动</b>（方案验收标准 4）。</li>
 *   <li>归档判定必须与检索侧新鲜度口径一致。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RetentionServiceTest {

    @Mock
    private RetentionProperties properties;
    @Mock
    private KnowledgeItemRepository itemRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private PythonServiceGateway pythonGateway;

    private RetentionService service;

    @BeforeEach
    void setUp() {
        service = new RetentionService(properties, itemRepository, knowledgeBaseRepository,
                taskRepository, pythonGateway);
        when(properties.getBatchSize()).thenReturn(100);
        when(properties.getStaleThreshold()).thenReturn(0.2D);
        when(properties.getArchiveAfterStaleDays()).thenReturn(30);
        when(properties.getPurgeGraceDays()).thenReturn(7);
        when(itemRepository.findByLifecycleStateAfterId(anyString(), any(), anyInt()))
                .thenReturn(Collections.emptyList());
        when(itemRepository.findByKbIdAndLifecycleState(anyLong(), anyString(), anyInt()))
                .thenReturn(Collections.emptyList());
        when(itemRepository.findLifecycleExpired(anyString(), any(), anyInt()))
                .thenReturn(Collections.emptyList());
    }

    // ────────────────────────── 开关行为 ──────────────────────────

    @Test
    @DisplayName("总开关关闭：不查库、不改数据")
    void shouldDoNothingWhenDisabled() {
        when(properties.isEnabled()).thenReturn(false);

        RetentionRunResult result = service.runOnce();

        assertEquals(0, result.getScanned());
        assertEquals(0, result.getArchived());
        assertFalse(result.hasAction());
        verify(itemRepository, never()).findByLifecycleStateAfterId(anyString(), any(), anyInt());
        verify(itemRepository, never()).updateLifecycleState(anyLong(), anyString(), anyString(), any());
        verify(knowledgeBaseRepository, never()).findKbIdsWithRetention();
    }

    @Test
    @DisplayName("总开关开、归档关、清理关：只扫描不动作")
    void shouldNotActWhenSubSwitchesOff() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(false);

        RetentionRunResult result = service.runOnce();

        assertFalse(result.hasAction());
        verify(itemRepository, never()).updateLifecycleState(anyLong(), anyString(), anyString(), any());
        verify(knowledgeBaseRepository, never()).findKbIdsWithRetention();
    }

    // ────────────────────────── 自动归档 ──────────────────────────

    @Test
    @DisplayName("过时条目被归档：状态从 active 改为 archived")
    void shouldArchiveStaleItem() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(true);
        when(properties.isPurgeEnabled()).thenReturn(false);

        // 创建于 3 年前，EXP/365 半衰期下 freshness ≈ 0.5^3 ≈ 0.125 < 0.2
        KnowledgeItemEntity item = item(1L, 10L, LocalDateTime.now().minusDays(1100), null);
        when(itemRepository.findByLifecycleStateAfterId(eq("active"), isNull(), anyInt()))
                .thenReturn(List.of(item));
        when(itemRepository.updateLifecycleState(eq(1L), eq("active"), eq("archived"), any()))
                .thenReturn(1);

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getArchived());
        assertEquals(0, result.getFailed());
        verify(itemRepository).updateLifecycleState(eq(1L), eq("active"), eq("archived"), any());
    }

    @Test
    @DisplayName("新条目不被归档：年龄未超过阈值 + 缓冲期")
    void shouldNotArchiveFreshItem() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(true);
        when(properties.isPurgeEnabled()).thenReturn(false);

        KnowledgeItemEntity item = item(2L, 10L, LocalDateTime.now().minusDays(30), null);
        when(itemRepository.findByLifecycleStateAfterId(eq("active"), isNull(), anyInt()))
                .thenReturn(List.of(item));

        RetentionRunResult result = service.runOnce();

        assertEquals(0, result.getArchived());
        verify(itemRepository, never()).updateLifecycleState(anyLong(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("声明 decayModel=NONE 的永久知识永不归档")
    void shouldNeverArchivePermanentItem() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(true);
        when(properties.isPurgeEnabled()).thenReturn(false);

        KnowledgeItemEntity item = item(3L, 10L, LocalDateTime.now().minusDays(3000),
                "{\"decayModel\":\"NONE\"}");
        when(itemRepository.findByLifecycleStateAfterId(eq("active"), isNull(), anyInt()))
                .thenReturn(List.of(item));

        RetentionRunResult result = service.runOnce();

        assertEquals(0, result.getArchived());
    }

    @Test
    @DisplayName("状态被并发修改（update 返回 0）：计为跳过而非失败")
    void shouldCountSkipWhenStateAlreadyChanged() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(true);
        when(properties.isPurgeEnabled()).thenReturn(false);

        KnowledgeItemEntity item = item(4L, 10L, LocalDateTime.now().minusDays(1100), null);
        when(itemRepository.findByLifecycleStateAfterId(eq("active"), isNull(), anyInt()))
                .thenReturn(List.of(item));
        when(itemRepository.updateLifecycleState(anyLong(), anyString(), anyString(), any()))
                .thenReturn(0);

        RetentionRunResult result = service.runOnce();

        assertEquals(0, result.getArchived());
        assertEquals(1, result.getSkipped());
    }

    @Test
    @DisplayName("归档抛异常：计为失败，不影响其它条目")
    void shouldContinueWhenOneArchiveFails() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(true);
        when(properties.isPurgeEnabled()).thenReturn(false);

        KnowledgeItemEntity bad = item(5L, 10L, LocalDateTime.now().minusDays(1100), null);
        KnowledgeItemEntity good = item(6L, 10L, LocalDateTime.now().minusDays(1100), null);
        when(itemRepository.findByLifecycleStateAfterId(eq("active"), isNull(), anyInt()))
                .thenReturn(List.of(bad, good));
        when(itemRepository.updateLifecycleState(eq(5L), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("db error"));
        when(itemRepository.updateLifecycleState(eq(6L), anyString(), anyString(), any()))
                .thenReturn(1);

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getFailed());
        assertEquals(1, result.getArchived());
    }

    // ────────────────────────── 到期标记 ──────────────────────────

    @Test
    @DisplayName("没有知识库配置 retentionDays：到期标记完全跳过")
    void shouldSkipExpiryWhenNoKbConfigured() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(Collections.emptyList());

        service.runOnce();

        verify(itemRepository, never()).findByKbIdAndLifecycleState(anyLong(), anyString(), anyInt());
    }

    @Test
    @DisplayName("配置了 retentionDays 且条目超期：置为 pending_purge")
    void shouldMarkPendingPurgeWhenRetentionExpired() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(List.of(10L));
        when(knowledgeBaseRepository.getRetentionDays(10L)).thenReturn(30);

        KnowledgeItemEntity expired = item(7L, 10L, LocalDateTime.now().minusDays(60), null);
        when(itemRepository.findByKbIdAndLifecycleState(eq(10L), eq("active"), anyInt()))
                .thenReturn(List.of(expired));
        when(itemRepository.updateLifecycleState(eq(7L), eq("active"), eq("pending_purge"), any()))
                .thenReturn(1);

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getPendingPurged());
        verify(itemRepository).updateLifecycleState(eq(7L), eq("active"), eq("pending_purge"), any());
    }

    @Test
    @DisplayName("条目未超保留期：保持 active")
    void shouldNotExpireItemWithinRetention() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(List.of(10L));
        when(knowledgeBaseRepository.getRetentionDays(10L)).thenReturn(30);

        KnowledgeItemEntity fresh = item(8L, 10L, LocalDateTime.now().minusDays(5), null);
        when(itemRepository.findByKbIdAndLifecycleState(eq(10L), eq("active"), anyInt()))
                .thenReturn(List.of(fresh));

        RetentionRunResult result = service.runOnce();

        assertEquals(0, result.getPendingPurged());
    }

    // ────────────────────────── 物理清理 ──────────────────────────

    @Test
    @DisplayName("宽限期已满：创建 delete_index 任务并软删")
    void shouldPurgeExpiredItem() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(Collections.emptyList());

        KnowledgeItemEntity expired = item(9L, 10L, LocalDateTime.now().minusDays(90), null);
        expired.setLifecycleState("pending_purge");
        when(itemRepository.findLifecycleExpired(eq("pending_purge"), any(), anyInt()))
                .thenReturn(List.of(expired));
        when(taskRepository.hasActiveTaskForItem(9L)).thenReturn(false);

        ItemChunkEntity chunk = new ItemChunkEntity();
        chunk.setVectorId("vec-9");
        chunk.setChunkId("chunk-9");
        when(itemRepository.listAllChunksByItemId(9L)).thenReturn(List.of(chunk));

        TaskEntity task = new TaskEntity();
        task.setTaskCode("delete_index-9-1");
        when(taskRepository.createDeleteIndexTask(eq(9L), any(), anyList(), anyList())).thenReturn(task);

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getPurged());
        verify(taskRepository).createDeleteIndexTask(eq(9L), any(), eq(List.of("vec-9")), eq(List.of("chunk-9")));
        verify(pythonGateway).notifyTask("delete_index-9-1");
        verify(itemRepository).softDelete(9L);
    }

    @Test
    @DisplayName("已有活跃任务：跳过清理，不重复建任务")
    void shouldSkipPurgeWhenActiveTaskExists() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(Collections.emptyList());

        KnowledgeItemEntity expired = item(11L, 10L, LocalDateTime.now().minusDays(90), null);
        when(itemRepository.findLifecycleExpired(eq("pending_purge"), any(), anyInt()))
                .thenReturn(List.of(expired));
        when(taskRepository.hasActiveTaskForItem(11L)).thenReturn(true);

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getSkipped());
        assertEquals(0, result.getPurged());
        verify(taskRepository, never()).createDeleteIndexTask(anyLong(), any(), anyList(), anyList());
    }

    @Test
    @DisplayName("无索引副本的条目：直接软删元数据，不建 delete_index 任务")
    void shouldSoftDeleteWithoutChunks() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(Collections.emptyList());

        KnowledgeItemEntity expired = item(12L, 10L, LocalDateTime.now().minusDays(90), null);
        when(itemRepository.findLifecycleExpired(eq("pending_purge"), any(), anyInt()))
                .thenReturn(List.of(expired));
        when(taskRepository.hasActiveTaskForItem(12L)).thenReturn(false);
        when(itemRepository.listAllChunksByItemId(12L)).thenReturn(new ArrayList<>());

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getPurged());
        verify(taskRepository, never()).createDeleteIndexTask(anyLong(), any(), anyList(), anyList());
        verify(itemRepository).softDelete(12L);
    }

    @Test
    @DisplayName("通知 Python 失败：本地软删仍执行，任务留给补偿调度器重放")
    void shouldStillSoftDeleteWhenNotifyFails() {
        when(properties.isEnabled()).thenReturn(true);
        when(properties.isArchiveEnabled()).thenReturn(false);
        when(properties.isPurgeEnabled()).thenReturn(true);
        when(knowledgeBaseRepository.findKbIdsWithRetention()).thenReturn(Collections.emptyList());

        KnowledgeItemEntity expired = item(13L, 10L, LocalDateTime.now().minusDays(90), null);
        when(itemRepository.findLifecycleExpired(eq("pending_purge"), any(), anyInt()))
                .thenReturn(List.of(expired));
        when(taskRepository.hasActiveTaskForItem(13L)).thenReturn(false);

        ItemChunkEntity chunk = new ItemChunkEntity();
        chunk.setVectorId("vec-13");
        chunk.setChunkId("chunk-13");
        when(itemRepository.listAllChunksByItemId(13L)).thenReturn(List.of(chunk));

        TaskEntity task = new TaskEntity();
        task.setTaskCode("delete_index-13-1");
        when(taskRepository.createDeleteIndexTask(eq(13L), any(), anyList(), anyList())).thenReturn(task);
        org.mockito.Mockito.doThrow(new RuntimeException("python down"))
                .when(pythonGateway).notifyTask("delete_index-13-1");

        RetentionRunResult result = service.runOnce();

        assertEquals(1, result.getPurged());
        verify(itemRepository).softDelete(13L);
    }

    // ────────────────────────── 手动操作 ──────────────────────────

    @Test
    @DisplayName("手动归档不受总开关限制")
    void manualArchiveIgnoresGlobalSwitch() {
        when(properties.isEnabled()).thenReturn(false);
        when(itemRepository.updateLifecycleState(eq(20L), isNull(), eq("archived"), any()))
                .thenReturn(1);

        assertTrue(service.archiveItem(20L));
        verify(itemRepository).updateLifecycleState(eq(20L), isNull(), eq("archived"), any());
    }

    @Test
    @DisplayName("手动恢复归档：只改状态，不触发 reindex")
    void manualRestoreDoesNotReindex() {
        when(itemRepository.updateLifecycleState(eq(21L), isNull(), eq("active"), any()))
                .thenReturn(1);

        assertTrue(service.restoreItem(21L));
        verify(itemRepository).updateLifecycleState(eq(21L), isNull(), eq("active"), any());
        // 恢复不重建索引 —— 方案验收标准 2
        verify(taskRepository, never()).createDeleteIndexTask(anyLong(), any(), anyList(), anyList());
    }

    @Test
    @DisplayName("传入 null itemId：直接返回 false，不查库")
    void shouldRejectNullItemId() {
        assertFalse(service.archiveItem(null));
        assertFalse(service.restoreItem(null));
        verify(itemRepository, never()).updateLifecycleState(any(), any(), any(), any());
    }

    // ────────────────────────── 辅助 ──────────────────────────

    private KnowledgeItemEntity item(Long id, Long kbId, LocalDateTime createdAt, String extAttrs) {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(id);
        entity.setKbId(kbId);
        entity.setTitle("doc-" + id);
        entity.setStatus("active");
        entity.setLifecycleState("active");
        entity.setCreatedAt(createdAt);
        entity.setUpdateTime(createdAt);
        entity.setExtAttrs(extAttrs);
        return entity;
    }
}
