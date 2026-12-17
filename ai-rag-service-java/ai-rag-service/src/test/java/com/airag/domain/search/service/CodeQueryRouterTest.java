package com.airag.domain.search.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 阶段 3 代码查询形态识别测试。 */
class CodeQueryRouterTest {

    @Test
    void symbolQueryUsesKeywordChannel() {
        assertEquals(CodeQueryRouter.Shape.SYMBOL, CodeQueryRouter.detect("compute_backoff"));
        assertEquals("keyword", CodeQueryRouter.resolveSearchMode("RetryPolicy.compute_backoff()"));
        assertEquals(CodeQueryRouter.Shape.SYMBOL, CodeQueryRouter.detect("SearchDomainService.java"));
    }

    @Test
    void naturalLanguageQueryUsesVectorChannel() {
        assertEquals(CodeQueryRouter.Shape.NATURAL, CodeQueryRouter.detect("这个重试算法是怎么计算下一次时间的"));
        assertEquals("vector", CodeQueryRouter.resolveSearchMode("这个重试算法是怎么计算下一次时间的"));
    }

    @Test
    void symbolQueryIsNormalizedForKeywordChannel() {
        assertEquals("RetryPolicy compute_backoff",
                CodeQueryRouter.normalizeForKeyword("RetryPolicy.compute_backoff()"));
    }

    @Test
    void mixedQueryUsesHybridChannel() {
        assertEquals(CodeQueryRouter.Shape.MIXED, CodeQueryRouter.detect("RetryPolicy 的重试策略模块里指数退避是怎么实现的"));
        assertEquals("hybrid", CodeQueryRouter.resolveSearchMode("RetryPolicy 的重试策略模块里指数退避是怎么实现的"));
    }
}
