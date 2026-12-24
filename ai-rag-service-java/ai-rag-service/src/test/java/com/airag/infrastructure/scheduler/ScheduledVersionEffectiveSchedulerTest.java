package com.airag.infrastructure.scheduler;

import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 版本定时生效调度器：开关、CAS 幂等、翻转任务 payload、失败降级。
 *
 * <p>覆盖用户场景：当前 V19 生效，V20 排期下月 1 号，到点投递 ROLLBACK 翻转任务，
 * 复用现有 is_effective 翻转 + 回调链路。</p>
 */
class ScheduledVersionEffectiveSchedulerTest {

    private KnowledgeItemRepository itemRepository;
    private TaskRepository taskRepository;
    private ScheduledVersionEffectiveScheduler scheduler;

    private ItemVersionEntity version(long rowId, long itemId, int seq, String versionNo) {
        ItemVersionEntity v = new ItemVersionEntity();
        v.setId(rowId);
        v.setItemId(itemId);
        v.setVersionSeq(seq);
        v.setVersionNo(versionNo);
        v.setEffectiveAt("2027-01-01 00:00:00");
        v.setEffectiveState("scheduled");
        return v;
    }

    @BeforeEach
    void setUp() {
        itemRepository = mock(KnowledgeItemRepository.class);
        taskRepository = mock(TaskRepository.class);
        scheduler = new ScheduledVersionEffectiveScheduler(itemRepository, taskRepository);
        scheduler.setEnabledForTest(true);
        scheduler.setBatchSizeForTest(50);
    }

    @Test
    void disabledDoesNotScan() {
        scheduler.setEnabledForTest(false);
        scheduler.fireDueVersions();
        verify(itemRepository, never()).findDueScheduledVersions(anyInt());
        verify(taskRepository, never()).saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                any(), any(), anyString(), anyString());
    }

    @Test
    void noDueVersionsDoesNothing() {
        when(itemRepository.findDueScheduledVersions(anyInt())).thenReturn(List.of());
        scheduler.fireDueVersions();
        verify(taskRepository, never()).saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                any(), any(), anyString(), anyString());
    }

    @Test
    void firesRollbackTaskWithContentVersion() {
        when(itemRepository.findDueScheduledVersions(anyInt()))
                .thenReturn(List.of(version(1L, 100L, 20, "v20")));
        when(itemRepository.fireScheduledVersion(1L)).thenReturn(1);

        scheduler.fireDueVersions();

        ArgumentCaptor<String> payloadCap = ArgumentCaptor.forClass(String.class);
        verify(taskRepository, times(1)).saveTask(
                anyString(), eq(TaskType.ROLLBACK), eq(TaskStatus.PENDING),
                eq(100L), any(), eq(SourceType.UPLOAD), payloadCap.capture());
        String payload = payloadCap.getValue();
        assertTrue(payload.contains("\"contentVersion\":20"), payload);
        assertTrue(payload.contains("\"itemId\":100"), payload);
        assertTrue(payload.contains("scheduledEffective"), payload);
        assertTrue(payload.contains("2027-01-01 00:00:00"), payload);
    }

    @Test
    void casLoserIsSkippedNoDuplicateTask() {
        when(itemRepository.findDueScheduledVersions(anyInt()))
                .thenReturn(List.of(version(1L, 100L, 20, "v20")));
        // CAS 返回 0：已被其它实例抢先处理
        when(itemRepository.fireScheduledVersion(1L)).thenReturn(0);

        scheduler.fireDueVersions();

        verify(taskRepository, never()).saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                any(), any(), anyString(), anyString());
    }

    @Test
    void scanFailureDegradesGracefully() {
        when(itemRepository.findDueScheduledVersions(anyInt()))
                .thenThrow(new RuntimeException("db down"));
        scheduler.fireDueVersions(); // 不抛异常
        verify(taskRepository, never()).saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                any(), any(), anyString(), anyString());
    }

    @Test
    void perVersionFailureDoesNotBlockOthers() {
        when(itemRepository.findDueScheduledVersions(anyInt()))
                .thenReturn(List.of(version(1L, 100L, 20, "v20"), version(2L, 101L, 5, "v5")));
        when(itemRepository.fireScheduledVersion(1L)).thenReturn(1);
        when(itemRepository.fireScheduledVersion(2L)).thenReturn(1);
        // 第一条投递抛异常
        org.mockito.Mockito.doThrow(new RuntimeException("insert fail")).when(taskRepository)
                .saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                        eq(100L), any(), eq(SourceType.UPLOAD), anyString());

        scheduler.fireDueVersions();

        // 第二条仍被投递
        verify(taskRepository, times(1)).saveTask(anyString(), any(TaskType.class), any(TaskStatus.class),
                eq(101L), any(), eq(SourceType.UPLOAD), anyString());
        // 第一条抢占被回滚为 scheduled，下一轮可重试；第二条不回滚
        verify(itemRepository, times(1)).requeueFiredVersion(1L);
        verify(itemRepository, never()).requeueFiredVersion(2L);
    }
}
