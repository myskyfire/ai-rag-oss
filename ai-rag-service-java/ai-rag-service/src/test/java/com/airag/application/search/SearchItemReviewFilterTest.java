package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 检索审批态过滤单测：只放行 published、fail-closed、FAQ 保留。
 */
class SearchItemReviewFilterTest {

    private KnowledgeItemRepository itemRepository;
    private SearchItemReviewFilter filter;

    @BeforeEach
    void setUp() {
        itemRepository = mock(KnowledgeItemRepository.class);
        filter = new SearchItemReviewFilter(itemRepository);
        ReflectionTestUtils.setField(filter, "enabled", true);
    }

    private SearchHitVO hit(String itemId) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        return h;
    }

    private KnowledgeItemEntity item(long id, String reviewStatus) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setReviewStatus(reviewStatus);
        return e;
    }

    @Test
    @DisplayName("只放行 published，剔除 in_review")
    void onlyPublishedKept() {
        when(itemRepository.findByIds(anyList())).thenReturn(List.of(
                item(1L, "published"), item(2L, "in_review")));
        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));
        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
    }

    @Test
    @DisplayName("approved_pending_index 已批准待入库也不得检索")
    void approvedPendingIndexNotKept() {
        when(itemRepository.findByIds(anyList())).thenReturn(List.of(
                item(1L, "approved_pending_index"), item(2L, "published")));
        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));
        assertEquals(1, result.size());
        assertEquals("2", result.get(0).getItemId());
    }

    @Test
    @DisplayName("FAQ 命中（faq- 前缀）不被过滤")
    void faqHitKept() {
        when(itemRepository.findByIds(anyList())).thenReturn(List.of());
        List<SearchHitVO> result = filter.filter(List.of(hit("faq-123")));
        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("查库异常时 fail-closed：剔除全部知识条目，仅保留 FAQ")
    void exceptionFailsClosed() {
        when(itemRepository.findByIds(anyList())).thenThrow(new RuntimeException("db down"));
        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2"), hit("faq-9")));
        assertEquals(1, result.size());
        assertEquals("faq-9", result.get(0).getItemId());
    }

    @Test
    @DisplayName("关闭开关时不过滤（紧急回滚）")
    void disabledPassesThrough() {
        ReflectionTestUtils.setField(filter, "enabled", false);
        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));
        assertEquals(2, result.size());
        verifyNoInteractions(itemRepository);
    }
}
