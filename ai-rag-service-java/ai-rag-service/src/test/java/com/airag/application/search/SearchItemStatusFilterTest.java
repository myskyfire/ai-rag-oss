package com.airag.application.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link SearchItemStatusFilter} 单元测试。
 *
 * <p>这个类会改变检索返回内容，是本轮唯一触及检索主链路的改动，
 * 故重点验证「默认关闭时零影响」与「fail-open」两条安全性质。</p>
 */
@ExtendWith(MockitoExtension.class)
class SearchItemStatusFilterTest {

    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;

    private SearchItemStatusFilter filter;

    @BeforeEach
    void setUp() {
        filter = new SearchItemStatusFilter(knowledgeItemRepository);
    }

    @Test
    @DisplayName("开关关闭时原样返回，且不查数据库")
    void disabledReturnsSameList() {
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"));
        List<SearchHitVO> result = filter.filter(hits);

        assertSame(hits, result, "关闭时必须返回同一引用，证明零改动");
        assertTrue(!filter.isEnabled());
        verify(knowledgeItemRepository, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("开启后过滤掉非 active 条目")
    void filtersNonActiveItems() {
        enableFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "active"), item(2L, "draft"), item(3L, "archived")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2"), hit("3")));

        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
    }

    @Test
    @DisplayName("开启后 active 条目全部保留")
    void keepsAllActive() {
        enableFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "active"), item(2L, "active")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));

        assertEquals(2, result.size());
    }

    @Test
    @DisplayName("查询异常时 fail-open，返回原列表不过滤")
    void failOpenOnRepositoryError() {
        enableFilter();
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"));
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenThrow(new RuntimeException("DB timeout"));

        List<SearchHitVO> result = filter.filter(hits);

        assertSame(hits, result, "查不到状态时必须放行，不能因过滤组件故障让用户搜不到东西");
    }

    @Test
    @DisplayName("DB 里查不到的条目保留（索引残留交由补偿链路处理）")
    void keepsHitsMissingInDatabase() {
        enableFilter();
        // 只返回 item 1，item 2 在 DB 中不存在
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "active")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));

        assertEquals(2, result.size(), "查不到的不应被当作不可见而过滤");
    }

    @Test
    @DisplayName("itemId 非数字时保留，不因数据不规范丢结果")
    void keepsUnparsableItemId() {
        enableFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "active")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("not-a-number")));

        assertEquals(2, result.size());
    }

    @Test
    @DisplayName("空列表与 null 直接返回，不查库")
    void handlesEmptyInput() {
        enableFilter();
        assertTrue(filter.filter(null) == null);
        assertTrue(filter.filter(List.of()).isEmpty());
        verify(knowledgeItemRepository, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("status 大小写不敏感")
    void statusComparisonIsCaseInsensitive() {
        enableFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "ACTIVE")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1")));

        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("可配置多个可见状态")
    void supportsMultipleVisibleStatuses() {
        enableFilter();
        setField("visibleStatusesConfig", "active,draft");
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(item(1L, "active"), item(2L, "draft"), item(3L, "archived")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2"), hit("3")));

        assertEquals(2, result.size(), "灰度时可先放开 draft 观察影响面");
    }

    // ── 生命周期过滤（能力 3 主体）──

    @Test
    @DisplayName("生命周期开关关闭时，filter(hits, true) 也不查库、原样返回")
    void lifecycleFilterDisabledReturnsSameList() {
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"));
        List<SearchHitVO> result = filter.filter(hits, true);

        assertSame(hits, result);
        verify(knowledgeItemRepository, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("开启生命周期过滤：archived 默认不返回")
    void archivedExcludedByDefault() {
        enableLifecycleFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(
                        itemWithLifecycle(1L, "active"),
                        itemWithLifecycle(2L, "archived"),
                        itemWithLifecycle(3L, "pending_purge")));

        List<SearchHitVO> result = filter.filter(
                List.of(hit("1"), hit("2"), hit("3")), false);

        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
    }

    @Test
    @DisplayName("includeArchived=true 召回 archived，但 pending_purge 仍不返回")
    void includeArchivedReturnsArchivedOnly() {
        enableLifecycleFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(
                        itemWithLifecycle(1L, "active"),
                        itemWithLifecycle(2L, "archived"),
                        itemWithLifecycle(3L, "pending_purge")));

        List<SearchHitVO> result = filter.filter(
                List.of(hit("1"), hit("2"), hit("3")), true);

        assertEquals(2, result.size(), "待清理条目即便显式要求也不返回，否则「已清理」承诺落空");
        assertEquals("1", result.get(0).getItemId());
        assertEquals("2", result.get(1).getItemId());
    }

    @Test
    @DisplayName("lifecycle_state 为 null 的存量数据按 active 处理")
    void nullLifecycleTreatedAsActive() {
        enableLifecycleFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(itemWithLifecycle(1L, null)));

        List<SearchHitVO> result = filter.filter(List.of(hit("1")), false);

        assertEquals(1, result.size(), "「没标记」当成「正常」，比当成「已归档」安全");
    }

    @Test
    @DisplayName("status 与 lifecycle 两个开关独立生效")
    void bothFiltersWorkIndependently() {
        enableFilter();
        enableLifecycleFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(
                        itemFull(1L, "active", "active"),
                        itemFull(2L, "draft", "active"),
                        itemFull(3L, "active", "archived")));

        List<SearchHitVO> result = filter.filter(
                List.of(hit("1"), hit("2"), hit("3")), false);

        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
    }

    @Test
    @DisplayName("只开 lifecycle 开关时，draft 不被过滤")
    void lifecycleOnlyDoesNotFilterDraft() {
        enableLifecycleFilter();
        when(knowledgeItemRepository.selectBatchIds(any()))
                .thenReturn(List.of(itemFull(1L, "draft", "active")));

        List<SearchHitVO> result = filter.filter(List.of(hit("1")), false);

        assertEquals(1, result.size(), "两个开关分开就是为了能只开归档过滤而不误伤 draft");
    }

    // ── helpers ──

    private void enableFilter() {
        setField("enabled", Boolean.TRUE);
    }

    private void enableLifecycleFilter() {
        setField("lifecycleFilterEnabled", Boolean.TRUE);
    }

    private void setField(String name, Object value) {
        try {
            java.lang.reflect.Field field = SearchItemStatusFilter.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(filter, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private SearchHitVO hit(String itemId) {
        SearchHitVO hit = new SearchHitVO();
        hit.setItemId(itemId);
        hit.setTitle("t" + itemId);
        hit.setSnippet("s" + itemId);
        hit.setScore(0.9);
        return hit;
    }

    private KnowledgeItemEntity item(Long id, String status) {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(id);
        entity.setStatus(status);
        return entity;
    }

    private KnowledgeItemEntity itemWithLifecycle(Long id, String lifecycleState) {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(id);
        entity.setStatus("active");
        entity.setLifecycleState(lifecycleState);
        return entity;
    }

    private KnowledgeItemEntity itemFull(Long id, String status, String lifecycleState) {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(id);
        entity.setStatus(status);
        entity.setLifecycleState(lifecycleState);
        return entity;
    }
}
