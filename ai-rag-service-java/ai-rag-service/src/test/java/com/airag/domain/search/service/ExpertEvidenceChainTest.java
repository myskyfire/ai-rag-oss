package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L3 专家模式证据追链线索抽取测试（规则驱动，零 LLM）。
 *
 * <p>验证 collectExpertClues 的三类线索：query 精确项、证据引用线索、子问题种子，
 * 以及"只抽真实出现的模式、不猜测、有上限"的约束。</p>
 */
class ExpertEvidenceChainTest {

    private static SearchHitVO hit(String snippet, String sourceRef) {
        SearchHitVO h = new SearchHitVO();
        h.setSnippet(snippet);
        h.setSourceRef(sourceRef);
        h.setChunkId("c-" + snippet.hashCode());
        return h;
    }

    @Test
    void extractsExactTokensFromQueryFirst() {
        List<String> clues = SearchDomainService.collectExpertClues(List.of(),
            "V1.61.0 版本的 RAG_SEARCH_EXPERT 配置是什么", List.of());
        assertTrue(clues.contains("V1.61.0") || clues.stream().anyMatch(c -> c.contains("61")),
            "应优先抽取版本号/标识符作为 verify_source 线索");
        assertTrue(clues.stream().anyMatch(c -> c.contains("RAG_SEARCH_EXPERT")),
            "应抽取大写标识符");
    }

    @Test
    void extractsBookTitleAndWikiLinkFromSnippet() {
        List<String> clues = SearchDomainService.collectExpertClues(
            List.of(hit("详见《检索增强设计方案》与 [[专家模式追链]] 章节", null)),
            "普通查询", List.of());
        assertTrue(clues.stream().anyMatch(c -> c.contains("检索增强设计方案")), "应抽书名号引用");
        assertTrue(clues.stream().anyMatch(c -> c.contains("专家模式追链")), "应抽 [[wiki]] 链接");
    }

    @Test
    void extractsSourceRefAndSubQueries() {
        List<String> clues = SearchDomainService.collectExpertClues(
            List.of(hit("正文片段", "doc://ops/handbook")),
            "查询", List.of("子问题甲", "子问题乙"));
        assertTrue(clues.contains("doc://ops/handbook"), "应抽 sourceRef");
        assertTrue(clues.contains("子问题甲"));
        assertTrue(clues.contains("子问题乙"));
    }

    @Test
    void noCluesWhenNoPatterns() {
        List<String> clues = SearchDomainService.collectExpertClues(
            List.of(hit("普通正文无引用", null)), "简单问题", List.of());
        assertTrue(clues.isEmpty(), "没有可抽模式时不猜测线索");
    }

    @Test
    void clueCountIsCapped() {
        StringBuilder snippet = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            snippet.append("见《文档").append(i).append("》");
        }
        List<String> clues = SearchDomainService.collectExpertClues(
            List.of(hit(snippet.toString(), null)), "ABC123 DEF456 GHI789", List.of("子问题"));
        assertTrue(clues.size() <= 8, "线索总数必须有上限（防预算失控）");
        assertFalse(clues.isEmpty());
    }
}
