package com.airag.domain.search.service;

import com.airag.domain.search.service.QueryRouteResolver.Decision;
import com.airag.domain.search.service.QueryRouteResolver.Tier;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryRouteResolverTest {

    @Test
    void shouldRouteSingleIntentQueryToL0() {
        Decision decision = QueryRouteResolver.resolve("visibilityScope 有哪些取值", "AUTO");
        assertEquals(Tier.L0, decision.tier());
        assertFalse(decision.negation());
        assertTrue(decision.subQueries().isEmpty());
    }

    @Test
    void shouldRouteNegationQueryToL1AndExtractNegativeTerms() {
        Decision decision = QueryRouteResolver.resolve(
                "检索增强能力默认关闭的开关清单不要返回开启后的效果描述", "AUTO");
        assertEquals(Tier.L1, decision.tier());
        assertTrue(decision.negation());
        assertTrue(decision.negativeTerms().stream().anyMatch(t -> t.contains("开启后")),
                "应提取排除短语用于排干扰");
        assertTrue(decision.contrastAnchors().contains("默认关闭"));
    }

    @Test
    void shouldRouteExplicitMultihopQueryToL2AndSplitSubQueries() {
        Decision decision = QueryRouteResolver.resolve(
                "向量召回和 BM25 召回分别用什么检索载体，过滤字段有哪些", "AUTO");
        assertEquals(Tier.L2, decision.tier());
        assertEquals(2, decision.subQueries().size());
        assertTrue(decision.subQueries().stream().anyMatch(q -> q.contains("向量召回")));
        assertTrue(decision.subQueries().stream().anyMatch(q -> q.contains("BM25 召回")));
    }

    @Test
    void shouldPreferNegationRoutingOverClauseSplitting() {
        Decision decision = QueryRouteResolver.resolve(
                "visibilityScope 中已废弃、不再使用的取值（不要返回当前有效值）", "AUTO");
        assertEquals(Tier.L1, decision.tier());
        assertTrue(decision.contrastAnchors().contains("废弃"));
        assertTrue(decision.contrastAnchors().contains("不再用"));
    }

    @Test
    void shouldHonorExplicitQueryModeForAbTest() {
        Decision decision = QueryRouteResolver.resolve("不要返回设计目标章节", "l0");
        assertEquals(Tier.L0, decision.tier());
        assertFalse(decision.negation());
        assertEquals(List.of(), decision.subQueries());
    }

    @Test
    void expertModeIsExplicitOptInAndNeverAutoRouted() {
        // 显式 EXPERT → L3
        Decision expert = QueryRouteResolver.resolve("A 和 B 分别是什么", "EXPERT");
        assertEquals(Tier.L3, expert.tier());
        assertTrue(expert.reason().contains("EXPERT"));

        // 同样的查询走 AUTO 不会自动进入 L3
        Decision auto = QueryRouteResolver.resolve("A 和 B 分别是什么", "AUTO");
        assertTrue(auto.tier() != Tier.L3, "专家模式不进 AUTO 自动路由");

        // 大小写不敏感
        assertEquals(Tier.L3, QueryRouteResolver.resolve("单意图查询", "expert").tier());
    }

    @Test
    void expertModeCarriesSubQueriesAsChainSeeds() {
        Decision expert = QueryRouteResolver.resolve("向量召回和 BM25 召回分别用什么载体", "EXPERT");
        assertEquals(Tier.L3, expert.tier());
        assertEquals(2, expert.subQueries().size(), "L3 保留子问题作为追链种子");
    }

    @Test
    void illegalModeFallsBackToAutoNotL3() {
        Decision decision = QueryRouteResolver.resolve("简单查询", "NO_SUCH_MODE");
        assertTrue(decision.tier() != Tier.L3, "非法值按 AUTO 处理，不应落到 L3");
        assertEquals(Tier.L0, decision.tier());
    }
}
