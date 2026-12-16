package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class SearchDomainServiceTruncateTest {

    @Test
    void shouldTruncateToTopKAfterAllEnhancements() {
        List<SearchHitVO> hits = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            hits.add(hit("item-" + i));
        }

        List<SearchHitVO> result = SearchDomainService.truncateToTopK(hits, 2);

        assertEquals(2, result.size());
        assertEquals("item-0", result.get(0).getItemId());
        assertEquals("item-1", result.get(1).getItemId());
    }

    @Test
    void shouldKeepOriginalListWhenWithinLimit() {
        List<SearchHitVO> hits = List.of(hit("item-0"), hit("item-1"));

        List<SearchHitVO> result = SearchDomainService.truncateToTopK(hits, 5);

        assertSame(hits, result);
    }

    @Test
    void shouldReturnOriginalWhenTopKIsNonPositive() {
        List<SearchHitVO> hits = List.of(hit("item-0"));

        List<SearchHitVO> result = SearchDomainService.truncateToTopK(hits, 0);

        assertSame(hits, result);
    }

    private SearchHitVO hit(String itemId) {
        SearchHitVO hit = new SearchHitVO();
        hit.setItemId(itemId);
        return hit;
    }
}
