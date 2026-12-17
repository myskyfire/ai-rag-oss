package com.airag.domain.review;

import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 版本比对探针单测：LIKE 预筛 + 基础标题精确比对 + 边界防护。 */
class ItemVersionProbeTest {

    private KnowledgeItemRepository repository;
    private ItemVersionProbe probe;

    @BeforeEach
    void setUp() {
        repository = mock(KnowledgeItemRepository.class);
        probe = new ItemVersionProbe(repository);
    }

    private static KnowledgeItemEntity item(Long id, String title) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setTitle(title);
        return e;
    }

    @Test
    @DisplayName("同库同名不同版本命中，返回标题与版本号")
    void findsOtherVersions() {
        Page<KnowledgeItemEntity> page = new Page<>(1, 50);
        page.setRecords(List.of(item(1L, "员工手册 v1.0"), item(2L, "员工手册 v2.0")));
        when(repository.selectPageByFilter(eq(1L), any(), any(), any(), any(), any(),
            eq("员工手册"), eq(1), eq(50))).thenReturn(page);

        List<Map<String, Object>> hits = probe.findOtherVersions("员工手册 v2.0", "员工手册", 1L);
        assertEquals(2, hits.size());
        assertEquals("1.0", hits.get(0).get("version"));
        verify(repository).selectPageByFilter(eq(1L), any(), any(), any(), any(), any(),
            eq("员工手册"), eq(1), eq(50));
    }

    @Test
    @DisplayName("基础标题不同的文档被精确比对剔除")
    void filtersDifferentBaseTitle() {
        Page<KnowledgeItemEntity> page = new Page<>(1, 50);
        // LIKE '员工手册' 预筛可能带出无关标题，Java 侧需精确剔除
        page.setRecords(List.of(item(1L, "员工手册 v1.0"), item(2L, "员工手册补充说明 v3.0")));
        when(repository.selectPageByFilter(anyLong(), any(), any(), any(), any(), any(),
            anyString(), anyInt(), anyInt())).thenReturn(page);

        List<Map<String, Object>> hits = probe.findOtherVersions("员工手册 v2.0", "员工手册", 1L);
        assertEquals(1, hits.size());
        assertEquals(1L, hits.get(0).get("itemId"));
    }

    @Test
    @DisplayName("无版本号老文档也按原标题参与比对")
    void matchesLegacyTitleWithoutVersion() {
        Page<KnowledgeItemEntity> page = new Page<>(1, 50);
        page.setRecords(List.of(item(9L, "员工手册")));
        when(repository.selectPageByFilter(anyLong(), any(), any(), any(), any(), any(),
            anyString(), anyInt(), anyInt())).thenReturn(page);

        List<Map<String, Object>> hits = probe.findOtherVersions("员工手册 v2.0", "员工手册", 1L);
        assertEquals(1, hits.size());
        assertNull(hits.get(0).get("version"));
    }

    @Test
    @DisplayName("baseTitle/kbId 为空时直接返回空，不查库")
    void blankInputSkipsQuery() {
        assertTrue(probe.findOtherVersions(null, null, 1L).isEmpty());
        assertTrue(probe.findOtherVersions("  ", "  ", 1L).isEmpty());
        assertTrue(probe.findOtherVersions("员工手册 v2.0", "员工手册", null).isEmpty());
        verifyNoInteractions(repository);
    }
}
