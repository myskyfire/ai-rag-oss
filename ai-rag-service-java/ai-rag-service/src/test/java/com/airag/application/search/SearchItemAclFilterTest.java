package com.airag.application.search;

import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.domain.search.vo.SearchHitVO;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Tag;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 检索结果资源级 ACL 过滤器单元测试。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("检索 ACL 过滤单元测试")
@Tag("security-regression")
class SearchItemAclFilterTest {

    @Mock
    private PermissionCheckService permissionCheckService;

    private SearchItemAclFilter filter;

    @BeforeEach
    void setUp() throws Exception {
        filter = new SearchItemAclFilter(permissionCheckService);
        // @Value 字段在纯单测中不会被注入，手动打开以覆盖默认开启行为
        Field enabled = SearchItemAclFilter.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(filter, true);
    }

    @Test
    @DisplayName("无显式 deny 时全部保留")
    void noDeniedKeepsAll() {
        when(permissionCheckService.resolveExplicitlyDenied(eq("item"), any()))
            .thenReturn(Set.of());
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"), hit("3"));

        List<SearchHitVO> result = filter.filterItems(hits);

        assertSame(hits, result, "无拒绝时返回原引用");
    }

    @Test
    @DisplayName("显式 deny 的命中被剔除")
    void deniedHitsRemoved() {
        when(permissionCheckService.resolveExplicitlyDenied(eq("item"), any()))
            .thenReturn(Set.of(2L));

        List<SearchHitVO> result = filter.filterItems(List.of(hit("1"), hit("2"), hit("3")));

        assertEquals(2, result.size());
        assertTrue(result.stream().noneMatch(h -> "2".equals(h.getItemId())));
    }

    @Test
    @DisplayName("FAQ 命中走 faq 资源类型判定，不混入 item")
    void faqHitsUseFaqResourceType() {
        when(permissionCheckService.resolveExplicitlyDenied(eq("faq"), any()))
            .thenReturn(Set.of(7L));

        SearchHitVO faqHit = hit("faq-7");
        List<SearchHitVO> mixed = List.of(hit("1"), faqHit);
        List<SearchHitVO> result = filter.filterFaqs(mixed);

        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
        verify(permissionCheckService).resolveExplicitlyDenied(eq("faq"), any());
    }

    @Test
    @DisplayName("item 过滤跳过 faq-前缀命中，且解析失败的保留")
    void itemFilterSkipsFaqAndUnparseable() {
        when(permissionCheckService.resolveExplicitlyDenied(eq("item"), any()))
            .thenReturn(Set.of());

        List<SearchHitVO> hits = List.of(hit("faq-9"), hit("not-a-number"), hit("5"));
        List<SearchHitVO> result = filter.filterItems(hits);

        assertEquals(3, result.size(), "无法解析的命中一律保留");
    }

    @Test
    @DisplayName("空列表不触发判定查询")
    void emptyHitsSkipQuery() {
        filter.filterItems(List.of());
        verify(permissionCheckService, never()).resolveExplicitlyDenied(any(), any());
    }

    private SearchHitVO hit(String itemId) {
        SearchHitVO hit = new SearchHitVO();
        hit.setItemId(itemId);
        return hit;
    }
}
