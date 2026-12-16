package com.airag.domain.search.service;

import com.airag.domain.search.service.QueryRouteResolver.Decision;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchDomainServiceRoutingTest {

    @Test
    void shouldPenalizeExcludedChunkAndKeepContrastEvidenceOnTop() {
        Decision decision = QueryRouteResolver.resolve(
                "检索文档里召回准确性修复补记，不要返回设计目标章节", "L1");
        SearchHitVO good = hit("good", "18.5 召回准确性修复补记", "本轮修复了融合去重键问题");
        SearchHitVO forbidden = hit("forbidden", "3. 设计目标", "本设计用于支撑以下目标");

        List<SearchHitVO> result = SearchDomainService.applyNegationPenalties(
                List.of(forbidden, good), decision, 0.05d, 0.20d);

        assertEquals(1, result.size());
        assertEquals("good", result.get(0).getChunkId());
    }

    @Test
    void shouldKeepEvidenceFoundOnlyByLaterSubQueryWhenRrfMerging() {
        SearchHitVector firstRound = new SearchHitVector(
                List.of(hit("a", "A", ""), hit("b", "B", "")));
        SearchHitVector secondRound = new SearchHitVector(
                List.of(hit("c", "C", ""), hit("a", "A", "")));

        List<SearchHitVO> merged = SearchDomainService.rrfMerge(
                List.of(firstRound.hits(), secondRound.hits()), 10);

        assertEquals(3, merged.size());
        assertTrue(merged.stream().anyMatch(h -> "c".equals(h.getChunkId())),
                "只在子问题召回中出现的证据不能被基线吞掉");
        assertTrue(merged.get(0).getScore() > merged.get(2).getScore(),
                "被两轮同时命中的 chunk 应因 RRF 叠加而排在前面");
    }

    private record SearchHitVector(List<SearchHitVO> hits) {}

    private SearchHitVO hit(String chunkId, String title, String snippet) {
        SearchHitVO hit = new SearchHitVO();
        hit.setChunkId(chunkId);
        hit.setItemId("item-1");
        hit.setTitle(title);
        hit.setSnippet(snippet);
        hit.setScore(0.9d);
        return hit;
    }
}
