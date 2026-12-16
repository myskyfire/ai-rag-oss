package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E1/E3：权威度读取与排序测试。
 */
class AuthorityWeightingTest {

    private final AuthorityWeighting aw = new AuthorityWeighting();

    @Test
    void 读取合法权威度() {
        assertEquals(0.9, aw.readAuthority("{\"owner\":\"team-a\",\"authority\":0.9}"));
        assertEquals(0.5, aw.readAuthority("{\"authority\":\"0.5\"}"));
        assertEquals(1.0, aw.readAuthority("{\"authority\":1}"));
    }

    @Test
    void 缺失或越界权威度返回null() {
        assertNull(aw.readAuthority(null));
        assertNull(aw.readAuthority(""));
        assertNull(aw.readAuthority("{}"));
        assertNull(aw.readAuthority("{\"authority\":1.5}"));
        assertNull(aw.readAuthority("{\"authority\":-0.1}"));
        assertNull(aw.readAuthority("{\"authority\":\"abc\"}"));
        assertNull(aw.readAuthority("not-json"));
    }

    private SearchHitVO hit(String itemId, double score) {
        return new SearchHitVO(itemId, "t", "s", score);
    }

    @Test
    void 按权威度降序排序且缺失按0() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.9),   // authority 0.2
                hit("2", 0.8),   // authority 0.95
                hit("3", 0.7));  // 无 authority → 0

        Map<Long, String> ext = Map.of(
                1L, "{\"authority\":0.2}",
                2L, "{\"authority\":0.95}");

        List<SearchHitVO> sorted = aw.sortByAuthority(hits, id -> ext.get(id), false);

        assertEquals(List.of("2", "1", "3"), sorted.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    void 升序排序与非法itemId降级() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.9),
                hit("bad-id", 0.8),
                hit("2", 0.7));
        Map<Long, String> ext = Map.of(
                1L, "{\"authority\":0.9}",
                2L, "{\"authority\":0.1}");

        List<SearchHitVO> sorted = aw.sortByAuthority(hits, id -> ext.get(id), true);

        // bad-id 与 2 都是 0/0.1 区间：0.1(2) < 0(bad-id)? 不，0 < 0.1，故 bad-id 在前
        assertEquals(List.of("bad-id", "2", "1"), sorted.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    void 空列表原样返回() {
        assertTrue(aw.sortByAuthority(List.of(), id -> null, false).isEmpty());
    }
}
