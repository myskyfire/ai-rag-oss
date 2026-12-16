package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchDomainServiceCorrectiveMergeTest {

    @Test
    void shouldKeepExistingRelationOrSubgraphEvidenceWhenRecheckReturnsNonEmpty() {
        // primary: 关系/子图命中的唯一正确证据（分低，但不应被二次召回整体替换）
        SearchHitVO correctEvidence = hit("chunk-correct", "item-1", 0.1);
        // secondary: CRAG 二次召回返回的非空但不相关候选
        SearchHitVO irrelevantA = hit("chunk-irrelevant-a", "item-2", 0.9);
        SearchHitVO irrelevantB = hit("chunk-irrelevant-b", "item-3", 0.8);

        List<SearchHitVO> merged = SearchDomainService.mergeCandidateLists(
                List.of(correctEvidence), List.of(irrelevantA, irrelevantB));

        assertEquals(3, merged.size());
        assertTrue(merged.stream().anyMatch(h -> "chunk-correct".equals(h.getChunkId())),
                "既有关系/子图证据不能被二次召回整体替换");
    }

    @Test
    void shouldDeduplicateByChunkIdWhenRecheckOverlapsExisting() {
        SearchHitVO existing = hit("chunk-same", "item-1", 0.5);
        SearchHitVO duplicate = hit("chunk-same", "item-1", 0.9);

        List<SearchHitVO> merged = SearchDomainService.mergeCandidateLists(
                List.of(existing), List.of(duplicate));

        assertEquals(1, merged.size());
        assertEquals("chunk-same", merged.get(0).getChunkId());
    }

    private SearchHitVO hit(String chunkId, String itemId, double score) {
        SearchHitVO hit = new SearchHitVO();
        hit.setChunkId(chunkId);
        hit.setItemId(itemId);
        hit.setTitle("title-of-" + itemId);
        hit.setScore(score);
        return hit;
    }
}
