package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ContextAssemblyServiceTest {

    private static SearchHitVO hit(String itemId, String snippet) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        h.setChunkId(itemId + "::" + snippet.length());
        h.setTitle("标题-" + itemId);
        h.setSnippet(snippet);
        return h;
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    @Test
    void perItemCapKeepsDiverseSources() {
        List<SearchHitVO> hits = new ArrayList<>();
        for (int i = 0; i < 6; i++) hits.add(hit("1", "文档一内容" + i + repeat((char) ('甲' + i), 120)));
        for (int i = 0; i < 3; i++) hits.add(hit("2", "文档二内容" + i + repeat((char) ('子' + i), 120)));
        for (int i = 0; i < 3; i++) hits.add(hit("3", "文档三内容" + i + repeat((char) ('A' + i), 120)));

        ContextAssemblyService.Result result = ContextAssemblyService.assemble(
                hits, 8, new ContextAssemblyService.Options(6000, 2, true));

        assertEquals(6, result.hits().size());
        assertEquals(6, result.droppedByItemCap());
        long item1 = result.hits().stream().filter(h -> "1".equals(h.getItemId())).count();
        long item2 = result.hits().stream().filter(h -> "2".equals(h.getItemId())).count();
        long item3 = result.hits().stream().filter(h -> "3".equals(h.getItemId())).count();
        assertEquals(2, item1);
        assertEquals(2, item2);
        assertEquals(2, item3);
    }

    @Test
    void overlapDedupTrimsExpandedSharedChunksWithoutMutatingOriginal() {
        String shared = repeat('甲', 150);
        String uniqueB = "这是第二条独有的边界条件说明" + repeat('乙', 120);
        String expandedA = "【命中分块 #1】\n" + shared + "\n---\n[上下文分块 #2]\n" + uniqueB;
        String expandedB = "[上下文分块 #1]\n" + shared + "\n---\n【命中分块 #2】\n" + uniqueB;
        SearchHitVO a = hit("1", expandedA);
        SearchHitVO b = hit("1", expandedB);

        ContextAssemblyService.Result result = ContextAssemblyService.assemble(
                List.of(a, b), 6, ContextAssemblyService.Options.defaults());

        assertEquals(1, result.hits().size());
        assertEquals(1, result.droppedByOverlap());
        assertEquals(expandedA, a.getSnippet(), "原始检索证据不应被装配裁剪");
        assertEquals(expandedB, b.getSnippet(), "原始检索证据不应被装配裁剪");
    }

    @Test
    void overlapDedupTrimsAdjacentPrefixOverlap() {
        String shared = repeat('甲', 200);
        String tail = "后续独立段落包含新的规则与示例" + repeat('乙', 150);
        SearchHitVO a = hit("1", shared);
        SearchHitVO b = hit("2", shared + tail);

        ContextAssemblyService.Result result = ContextAssemblyService.assemble(
                List.of(a, b), 6, ContextAssemblyService.Options.defaults());

        assertEquals(2, result.hits().size());
        assertEquals(0, result.droppedByOverlap());
        assertTrue(result.hits().get(1).getSnippet().contains("后续独立段落"));
        assertFalse(result.hits().get(1).getSnippet().contains(shared));
        assertTrue(result.hits().get(1).getMetadata().containsKey("contextAssembly"));
    }

    @Test
    void tokenBudgetTrimsTailButKeepsAtLeastOneHit() {
        List<SearchHitVO> hits = List.of(
                hit("1", "第一条证据" + repeat('甲', 900)),
                hit("2", "第二条证据" + repeat('乙', 900)),
                hit("3", "第三条证据" + repeat('丙', 900)));

        ContextAssemblyService.Result result = ContextAssemblyService.assemble(
                hits, 6, new ContextAssemblyService.Options(300, 3, true));

        assertEquals(1, result.hits().size());
        assertTrue(result.hits().get(0).getSnippet().contains("…[上下文已按预算截断]"));
        assertTrue(result.estimatedTokens() <= 300);
        assertTrue(result.droppedByBudget() >= 1);
    }

    @Test
    void shortFaqSnippetIsNotDroppedByOverlap() {
        SearchHitVO longHit = hit("1", repeat('甲', 300));
        SearchHitVO faq = hit("faq-9", "标准口径：审批通过后生效");

        ContextAssemblyService.Result result = ContextAssemblyService.assemble(
                List.of(longHit, faq), 6, ContextAssemblyService.Options.defaults());

        assertEquals(2, result.hits().size());
        assertEquals("标准口径：审批通过后生效", result.hits().get(1).getSnippet());
        assertEquals(faq.getTitle(), result.hits().get(1).getTitle());
    }

    @Test
    void estimateTokensDistinguishesCjkAndAscii() {
        assertEquals(100, ContextAssemblyService.estimateTokens(repeat('中', 100)));
        assertEquals(25, ContextAssemblyService.estimateTokens("a".repeat(100)));
        assertEquals(0, ContextAssemblyService.estimateTokens(null));
    }
}
