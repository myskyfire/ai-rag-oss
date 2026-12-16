package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G3 检索诊断：top-N itemId:score 预览的只读格式化（不含正文、受 topN 限制）。 */
class RetrievalDiagnosticsTest {

    private static SearchHitVO hit(String itemId, Double score) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        h.setScore(score);
        h.setSnippet("这是不应该出现在诊断里的正文内容");
        return h;
    }

    @Test
    void formatsItemIdScoreOnly() {
        String preview = SearchDomainService.formatDiagnosticsPreview(
            List.of(hit("101", 0.9234), hit("102", 0.5)), 25);
        assertEquals("101:0.9234,102:0.5000", preview);
        assertTrue(!preview.contains("正文"), "诊断预览不得包含 chunk 正文");
    }

    @Test
    void respectsTopNLimit() {
        List<SearchHitVO> hits = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            hits.add(hit(String.valueOf(i), 1.0 - i / 10.0));
        }
        String preview = SearchDomainService.formatDiagnosticsPreview(hits, 3);
        assertEquals(3, preview.split(",").length);
    }

    @Test
    void handlesNullScoreAndEmptyInput() {
        assertEquals("", SearchDomainService.formatDiagnosticsPreview(null, 25));
        assertEquals("", SearchDomainService.formatDiagnosticsPreview(List.of(), 25));
        assertEquals("7:0", SearchDomainService.formatDiagnosticsPreview(List.of(hit("7", null)), 25));
    }
}
