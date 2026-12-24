package com.airag.application.datasource;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.datasource.dto.ApiPushCommand;
import com.airag.domain.datasource.dto.ApiPushItemCommand;
import com.airag.domain.enums.SourceType;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import com.airag.infrastructure.repository.SourceSyncSeqRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ApiPushUseCase 单元测试：通用推送协议白名单校验与任务编排。
 */
@ExtendWith(MockitoExtension.class)
class ApiPushUseCaseTest {

    @Mock
    private DataSourceRepository dataSourceRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private SourceSyncRunRepository sourceSyncRunRepository;
    @Mock
    private SourceSyncSeqRepository sourceSyncSeqRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    private ApiPushUseCase service() {
        return new ApiPushUseCase(dataSourceRepository, taskRepository, sourceSyncRunRepository,
                sourceSyncSeqRepository, knowledgeBaseRepository);
    }

    private KnowledgeBaseEntity knowledgeBaseWithTeam(Long teamId) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(3L);
        kb.setTeamId(teamId);
        return kb;
    }

    private DataSourceEntity apiPushSource() {
        DataSourceEntity entity = new DataSourceEntity();
        entity.setId(7L);
        entity.setKbId(3L);
        entity.setSourceType(SourceType.API_PUSH);
        entity.setStatus("active");
        return entity;
    }

    private ApiPushItemCommand documentItem(String sourceRef) {
        ApiPushItemCommand item = new ApiPushItemCommand();
        item.setSourceRef(sourceRef);
        item.setTitle("客户现场升级异常案例");
        item.setContentText("问题现象：升级中断……");
        item.setSourceUrl("https://internal.example.com/case/1");
        return item;
    }

    private ApiPushCommand command(ApiPushItemCommand... items) {
        ApiPushCommand command = new ApiPushCommand();
        command.setItems(List.of(items));
        return command;
    }

    private TaskEntity task() {
        TaskEntity task = new TaskEntity();
        task.setTaskCode("TASK_SYNC_PUSH");
        return task;
    }

    @Test
    void push应创建同步任务并透传规范化items() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        doAnswer(inv -> {
            inv.getArgument(0, com.airag.infrastructure.entity.SourceSyncRunEntity.class).setId(2001L);
            return null;
        }).when(sourceSyncRunRepository).insert(any());
        when(taskRepository.createSyncTask(eq(7L), eq("api_push"), eq(3L), any()))
            .thenAnswer(inv -> task());

        service().push(7L, command(documentItem("CASE-001")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskRepository).createSyncTask(eq(7L), eq("api_push"), eq(3L), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) payload.get("items");
        assertEquals(1, items.size());
        // 双读取路径兼容：title/itemTitle、contentText/rawText 均存在
        assertEquals("CASE-001", items.get(0).get("sourceRef"));
        assertEquals("客户现场升级异常案例", items.get(0).get("title"));
        assertEquals("客户现场升级异常案例", items.get(0).get("itemTitle"));
        assertEquals("问题现象：升级中断……", items.get(0).get("contentText"));
        assertEquals("问题现象：升级中断……", items.get(0).get("rawText"));
        assertEquals("api_push", items.get(0).get("sourceType"));
        assertEquals("document", items.get(0).get("knowledgeType"));
        assertEquals(3L, items.get(0).get("kbId"));
        verify(sourceSyncRunRepository).bindTaskCode(anyLong(), eq("TASK_SYNC_PUSH"));
    }

    @Test
    void push未带外部ID时应生成docKey并回传() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        doAnswer(inv -> {
            inv.getArgument(0, com.airag.infrastructure.entity.SourceSyncRunEntity.class).setId(2002L);
            return null;
        }).when(sourceSyncRunRepository).insert(any());
        when(taskRepository.createSyncTask(eq(7L), eq("api_push"), eq(3L), any()))
            .thenAnswer(inv -> task());

        ApiPushItemCommand item = documentItem(null);
        com.airag.domain.datasource.vo.SourceSyncRunVO result =
            service().push(7L, command(item));

        assertEquals(1, result.getItems().size());
        String generated = result.getItems().get(0).getDocKey();
        assertTrue(generated.startsWith("api_"));
        assertEquals(generated, result.getItems().get(0).getSourceRef());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskRepository).createSyncTask(eq(7L), eq("api_push"), eq(3L), payloadCaptor.capture());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) payloadCaptor.getValue().get("items");
        assertEquals(generated, items.get(0).get("sourceRef"));
        assertEquals(generated, items.get(0).get("docKey"));
    }

    @Test
    void push应接受业务方保存后回传的docKey作为身份() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(taskRepository.createSyncTask(anyLong(), anyString(), anyLong(), any())).thenAnswer(inv -> task());
        ApiPushItemCommand item = documentItem(null);
        item.setDocKey("CUSTOM-DOC-1");

        com.airag.domain.datasource.vo.SourceSyncRunVO result = service().push(7L, command(item));

        assertEquals("CUSTOM-DOC-1", result.getItems().get(0).getDocKey());
        assertEquals("CUSTOM-DOC-1", result.getItems().get(0).getSourceRef());
    }

    @Test
    void push应拒绝sourceRef与docKey不一致() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-A");
        item.setDocKey("CASE-B");

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应拒绝非api_push类型数据源() {
        DataSourceEntity feishu = apiPushSource();
        feishu.setSourceType(SourceType.FEISHU);
        when(dataSourceRepository.findById(7L)).thenReturn(feishu);

        BizException ex = assertThrows(BizException.class,
            () -> service().push(7L, command(documentItem("CASE-001"))));
        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
    }

    @Test
    void push应拒绝未知knowledgeType() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-002");
        item.setKnowledgeType("evil_type");

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应拒绝非法sourceUrl协议() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-003");
        item.setSourceUrl("file:///etc/passwd");

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应拒绝批内重复sourceRef() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());

        BizException ex = assertThrows(BizException.class,
            () -> service().push(7L, command(documentItem("CASE-004"), documentItem("CASE-004"))));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应拒绝缺正文的非index_only条目() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-005");
        item.setContentText("");
        item.setSummary("");

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应允许index_only模式仅带摘要() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(taskRepository.createSyncTask(anyLong(), anyString(), anyLong(), any())).thenAnswer(inv -> task());
        ApiPushItemCommand item = documentItem("CASE-006");
        item.setContentText("");
        item.setSummary("仅有摘要的索引条目");
        item.setIngestMode("index_only");

        service().push(7L, command(item));
        verify(taskRepository).createSyncTask(eq(7L), eq("api_push"), eq(3L), any());
    }

    @Test
    void push应校验faq条目必须有问答对() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-007");
        item.setKnowledgeType("faq");

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应限制extAttrs的键数量() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        ApiPushItemCommand item = documentItem("CASE-008");
        Map<String, Object> tooMany = new java.util.HashMap<>();
        for (int i = 1; i <= 17; i++) {
            tooMany.put("k" + i, "v");
        }
        item.setExtAttrs(tooMany);

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应写目标知识库归属团队并忽略推送方乱填团队() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(knowledgeBaseRepository.findById(3L)).thenReturn(knowledgeBaseWithTeam(9L));
        doAnswer(inv -> {
            inv.getArgument(0, com.airag.infrastructure.entity.SourceSyncRunEntity.class).setId(2003L);
            return null;
        }).when(sourceSyncRunRepository).insert(any());
        when(taskRepository.createSyncTask(eq(7L), eq("api_push"), eq(3L), any()))
            .thenAnswer(inv -> task());

        service().push(7L, command(documentItem("CASE-010")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskRepository).createSyncTask(eq(7L), eq("api_push"), eq(3L), payloadCaptor.capture());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) payloadCaptor.getValue().get("items");
        assertEquals(9L, items.get(0).get("teamId"));
    }

    @Test
    void push应拒绝与知识库归属不一致的teamId() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(knowledgeBaseRepository.findById(3L)).thenReturn(knowledgeBaseWithTeam(9L));
        ApiPushItemCommand item = documentItem("CASE-011");
        item.setTeamId(999L);

        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));
        assertEquals(ErrorCodes.BAD_REQUEST, ex.getCode());
    }

    @Test
    void push应拒绝禁用状态的数据源() {
        DataSourceEntity disabled = apiPushSource();
        disabled.setStatus("disabled");
        when(dataSourceRepository.findById(7L)).thenReturn(disabled);

        BizException ex = assertThrows(BizException.class,
            () -> service().push(7L, command(documentItem("CASE-009"))));
        assertEquals(ErrorCodes.UNPROCESSABLE, ex.getCode());
        assertTrue(ex.getMessage().contains("disabled"));
    }

    // ===== Q2：批幂等键 + 单调同步序号 =====

    @Test
    void 相同幂等键重复推送直接返回不建任务() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        com.airag.infrastructure.entity.SourceSyncRunEntity existing =
                new com.airag.infrastructure.entity.SourceSyncRunEntity();
        existing.setId(9001L);
        existing.setStatus("accepted");
        when(sourceSyncRunRepository.findByIdempotencyKey(7L, "batch-001")).thenReturn(existing);

        ApiPushCommand cmd = command(documentItem("CASE-100"));
        cmd.setIdempotencyKey("batch-001");

        service().push(7L, cmd);

        verify(taskRepository, org.mockito.Mockito.never()).createSyncTask(anyLong(), anyString(), anyLong(), any());
        verify(sourceSyncRunRepository, org.mockito.Mockito.never()).insert(any());
    }

    @Test
    void 单调序号推进成功时正常受理() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(sourceSyncSeqRepository.advance(7L, "CASE-200", 5L)).thenReturn(true);
        doAnswer(inv -> {
            inv.getArgument(0, com.airag.infrastructure.entity.SourceSyncRunEntity.class).setId(2002L);
            return null;
        }).when(sourceSyncRunRepository).insert(any());
        when(taskRepository.createSyncTask(eq(7L), eq("api_push"), eq(3L), any())).thenAnswer(inv -> task());

        ApiPushItemCommand item = documentItem("CASE-200");
        item.setSyncSeq(5L);
        service().push(7L, command(item));

        verify(sourceSyncSeqRepository).advance(7L, "CASE-200", 5L);
        verify(taskRepository).createSyncTask(eq(7L), eq("api_push"), eq(3L), any());
    }

    @Test
    void 旧序号被拒收且不建任务() {
        when(dataSourceRepository.findById(7L)).thenReturn(apiPushSource());
        when(sourceSyncSeqRepository.advance(7L, "CASE-300", 3L)).thenReturn(false);

        ApiPushItemCommand item = documentItem("CASE-300");
        item.setSyncSeq(3L);
        BizException ex = assertThrows(BizException.class, () -> service().push(7L, command(item)));

        assertEquals(ErrorCodes.CONFLICT, ex.getCode());
        verify(taskRepository, org.mockito.Mockito.never())
                .createSyncTask(anyLong(), anyString(), anyLong(), any());
    }
}
