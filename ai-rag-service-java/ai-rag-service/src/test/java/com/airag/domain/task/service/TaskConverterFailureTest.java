package com.airag.domain.task.service;

import com.airag.domain.enums.TaskStatus;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.domain.task.vo.TaskSummaryVO;
import com.airag.infrastructure.entity.TaskEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 任务失败原因透出与进度基准测试。
 */
class TaskConverterFailureTest {

    @Test
    void shouldExtractErrorSummaryFromMapToString() {
        String raw = "{schemaVersion=v1, phase=failed, errorCode=task_failed, "
                + "errorSummary=连接模型服务超时, detail=xxx}";
        assertEquals("连接模型服务超时", TaskConverter.cleanErrorMessage(raw));
    }

    @Test
    void shouldKeepPlainErrorMessage() {
        assertEquals("解析 PDF 失败：文件损坏", TaskConverter.cleanErrorMessage("解析 PDF 失败：文件损坏"));
    }

    @Test
    void shouldReturnNullForBlankError() {
        assertNull(TaskConverter.cleanErrorMessage(null));
        assertNull(TaskConverter.cleanErrorMessage("   "));
    }

    @Test
    void successProgressAlwaysHundredEvenWithStaleStageProgress() {
        TaskEntity task = new TaskEntity();
        task.setTaskStatus(TaskStatus.SUCCESS);
        TaskSummaryVO summary = TaskConverter.toSummary(task, 0, null, null, false);
        assertEquals(100, summary.getProgress());

        TaskDetailVO detail = TaskConverter.toDetail(task, 0);
        assertEquals(100, detail.getProgress());
    }

    @Test
    void processingProgressUsesRealStageProgress() {
        TaskEntity task = new TaskEntity();
        task.setTaskStatus(TaskStatus.PROCESSING);
        assertEquals(75, TaskConverter.toSummary(task, 75, null, null, false).getProgress());
        // 无阶段数据时回退 50
        assertEquals(50, TaskConverter.toSummary(task, null, null, null, false).getProgress());
    }

    @Test
    void ignoredStatusIsKnown() {
        assertEquals("ignored", TaskStatus.IGNORED.getCode());
    }
}
