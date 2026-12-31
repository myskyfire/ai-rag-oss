package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ext_attrs 排序工具单测：verified / referenceCount 排序此前只在白名单声明、未实现。
 */
class ExtAttrSortSupportTest {

    private SearchHitVO hit(String itemId, double score) {
        SearchHitVO vo = new SearchHitVO();
        vo.setItemId(itemId);
        vo.setScore(score);
        return vo;
    }

    @Test
    void shouldReadFlagFromBooleanNumberAndString() {
        assertEquals(1.0, ExtAttrSortSupport.readFlag("{\"verified\":true}", "verified"));
        assertEquals(1.0, ExtAttrSortSupport.readFlag("{\"verified\":1}", "verified"));
        assertEquals(1.0, ExtAttrSortSupport.readFlag("{\"verified\":\"true\"}", "verified"));
        assertEquals(0.0, ExtAttrSortSupport.readFlag("{\"verified\":false}", "verified"));
        assertEquals(0.0, ExtAttrSortSupport.readFlag("{}", "verified"));
        assertEquals(0.0, ExtAttrSortSupport.readFlag("not-json", "verified"));
        assertEquals(0.0, ExtAttrSortSupport.readFlag(null, "verified"));
    }

    @Test
    void shouldReadNumberFromNumberAndString() {
        assertEquals(7.0, ExtAttrSortSupport.readNumber("{\"referenceCount\":7}", "referenceCount"));
        assertEquals(2.5, ExtAttrSortSupport.readNumber("{\"referenceCount\":\"2.5\"}", "referenceCount"));
        assertEquals(0.0, ExtAttrSortSupport.readNumber("{\"referenceCount\":\"abc\"}", "referenceCount"));
        assertEquals(0.0, ExtAttrSortSupport.readNumber("{}", "referenceCount"));
    }

    @Test
    void shouldSortVerifiedDescWithMissingAsZero() {
        Map<Long, String> attrs = Map.of(
                1L, "{\"verified\":false}",
                2L, "{\"verified\":true}",
                3L, "{}");
        List<SearchHitVO> sorted = ExtAttrSortSupport.sortByExtAttr(
                List.of(hit("1", 0.9), hit("2", 0.5), hit("3", 0.9)),
                attrs::get,
                json -> ExtAttrSortSupport.readFlag(json, "verified"),
                false);
        assertEquals(List.of("2", "1", "3"), sorted.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    void shouldSortReferenceCountAscending() {
        Map<Long, String> attrs = Map.of(
                10L, "{\"referenceCount\":5}",
                20L, "{\"referenceCount\":1}",
                30L, "{}");
        List<SearchHitVO> sorted = ExtAttrSortSupport.sortByExtAttr(
                List.of(hit("10", 0.5), hit("20", 0.5), hit("30", 0.5)),
                attrs::get,
                json -> ExtAttrSortSupport.readNumber(json, "referenceCount"),
                true);
        assertEquals(List.of("30", "20", "10"), sorted.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    void shouldTolerateNonNumericItemIdAndNullHits() {
        List<SearchHitVO> sorted = ExtAttrSortSupport.sortByExtAttr(
                List.of(hit("abc", 0.1), hit("1", 0.2)),
                id -> "{\"referenceCount\":3}",
                json -> ExtAttrSortSupport.readNumber(json, "referenceCount"),
                false);
        assertEquals("1", sorted.get(0).getItemId());
        assertEquals(null, ExtAttrSortSupport.sortByExtAttr(null, id -> null, json -> 0.0, false));
    }
}