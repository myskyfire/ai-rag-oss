package com.airag.application.datasource;

import com.airag.common.exception.BizException;
import com.airag.domain.enums.SourceType;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.SourceSyncChangeSetEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.SourceSyncChangeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * D7：源删全量对账预览测试。
 */
class SourceSyncPreviewUseCaseTest {

    private DataSourceRepository sources;
    private KnowledgeItemRepository items;
    private SourceSyncChangeRepository previews;
    private KnowledgeItemDomainService itemService;
    private SourceSyncPreviewUseCase useCase;

    @BeforeEach
    void setUp() {
        sources = mock(DataSourceRepository.class);
        items = mock(KnowledgeItemRepository.class);
        previews = mock(SourceSyncChangeRepository.class);
        itemService = mock(KnowledgeItemDomainService.class);
        useCase = new SourceSyncPreviewUseCase(sources, items, previews, itemService);

        DataSourceEntity source = new DataSourceEntity();
        source.setKbId(100L);
        source.setSourceType(SourceType.API_PUSH);
        when(sources.findById(1L)).thenReturn(source);
    }

    private KnowledgeItemEntity item(long id, String sourceRef) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setSourceRef(sourceRef);
        return e;
    }

    @Test
    void 不完整清单直接拒绝不生成预览() {
        assertThrows(BizException.class,
                () -> useCase.preview(1L, Set.of("a"), false));
        verifyNoInteractions(previews);
    }

    @Test
    void 源端已无的条目生成删除候选() {
        when(items.findActiveByKbIdAndSourceType(100L, SourceType.API_PUSH))
                .thenReturn(List.of(item(1L, "a"), item(2L, "b"), item(3L, "c")));

        SourceSyncChangeSetEntity set = useCase.preview(1L, Set.of("a", "c"), true);

        assertEquals(1, set.getDeletionCandidateCount(), "源端缺 b，应出 1 个删除候选");
        assertTrue(set.getInventoryComplete());
        assertEquals("ready_for_review", set.getStatus());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<com.airag.infrastructure.entity.SourceSyncChangeEntity>> captor =
                ArgumentCaptor.forClass(List.class);
        verify(previews).save(any(SourceSyncChangeSetEntity.class), captor.capture());
        List<com.airag.infrastructure.entity.SourceSyncChangeEntity> changes = captor.getValue();
        assertEquals(1, changes.size());
        assertEquals(2L, changes.get(0).getItemId());
        assertEquals("b", changes.get(0).getSourceRef());
        assertEquals("delete_candidate", changes.get(0).getChangeType());
    }

    @Test
    void 源端清单齐全时无删除候选() {
        when(items.findActiveByKbIdAndSourceType(100L, SourceType.API_PUSH))
                .thenReturn(List.of(item(1L, "a"), item(2L, "b")));
        SourceSyncChangeSetEntity set = useCase.preview(1L, Set.of("a", "b"), true);
        assertEquals(0, set.getDeletionCandidateCount());
    }

    @Test
    void checksum基于排序后的refs与顺序无关() {
        when(items.findActiveByKbIdAndSourceType(100L, SourceType.API_PUSH)).thenReturn(List.of());
        SourceSyncChangeSetEntity s1 = useCase.preview(1L, new java.util.LinkedHashSet<>(List.of("b", "a")), true);
        SourceSyncChangeSetEntity s2 = useCase.preview(1L, new java.util.LinkedHashSet<>(List.of("a", "b")), true);
        assertEquals(s1.getChecksum(), s2.getChecksum(), "refs 顺序不同但集合相同，checksum 应一致");
    }
}
