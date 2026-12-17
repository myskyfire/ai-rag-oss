package com.airag.application.search;

import com.airag.application.chatbot.websearch.WebSearchFacade;
import com.airag.application.chatbot.websearch.WebSearchResult;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchIntent;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 统一意图路由（§12）单测：显式优先 / 默认关闭 / 保守回退 / web 与 EXPERT 互斥 / web 命中转换。
 */
class IntentRoutingServiceTest {

    private PythonServiceGateway gateway;
    private WebSearchFacade webFacade;
    private IntentRoutingService service;

    private void newService(boolean enabled) {
        gateway = mock(PythonServiceGateway.class);
        webFacade = mock(WebSearchFacade.class);
        service = new IntentRoutingService(gateway, webFacade);
        ReflectionTestUtils.setField(service, "enabled", enabled);
    }

    private SearchRequest req(String query) {
        SearchRequest r = new SearchRequest();
        r.setQuery(query);
        return r;
    }

    @Test
    void disabledByDefault_doesNotClassifyAndKeepsLegacy() {
        newService(false);
        SearchRequest r = req("今天天气怎么样");
        IntentRoutingService.Decision d = service.resolve(r);

        assertFalse(d.isApplied());
        assertEquals(SearchIntent.KB, d.getIntent());
        assertEquals("disabled", d.getSource());
        assertNull(r.getIntent(), "开关关闭时不得写入 intent，缓存键保持原样");
        verifyNoInteractions(gateway);
    }

    @Test
    void explicitIntentWins_evenWhenDisabledAndSkipsLlm() {
        newService(false); // 即便开关关闭，显式档位依然生效
        SearchRequest r = req("我们公司的报销标准");
        r.setIntent("chat");
        IntentRoutingService.Decision d = service.resolve(r);

        assertTrue(d.isApplied());
        assertEquals(SearchIntent.CHAT, d.getIntent());
        assertEquals("explicit", d.getSource());
        assertEquals("chat", r.getIntent());
        verifyNoInteractions(gateway, webFacade);
    }

    @Test
    void explicitWebClearsExpertMode() {
        newService(true);
        SearchRequest r = req("今天的新闻");
        r.setIntent("web");
        r.setQueryMode("EXPERT");
        IntentRoutingService.Decision d = service.resolve(r);

        assertEquals(SearchIntent.WEB, d.getIntent());
        assertEquals("AUTO", r.getQueryMode(), "web 与 EXPERT 互斥，必须降级 queryMode");
        assertEquals("web_expert_mutual_exclusion", d.getReason());
        verifyNoInteractions(gateway);
    }

    @Test
    void invalidExplicitFallsBackToClassification() {
        newService(true);
        when(gateway.routeIntent(anyString(), isNull())).thenReturn(
            new PythonServiceGateway.IntentRouteResult(SearchIntent.WEB, "ok", true));
        SearchRequest r = req("今天天气");
        r.setIntent("bogus"); // 非法显式值 → 按未指定处理，走 LLM 判定

        IntentRoutingService.Decision d = service.resolve(r);
        assertEquals(SearchIntent.WEB, d.getIntent());
        assertEquals("classified", d.getSource());
        verify(gateway).routeIntent(anyString(), isNull());
    }

    @Test
    void classificationFailure_fallsBackKbAndDoesNotWriteIntent() {
        newService(true);
        when(gateway.routeIntent(anyString(), isNull())).thenThrow(new RuntimeException("boom"));
        SearchRequest r = req("今天天气");

        IntentRoutingService.Decision d = service.resolve(r);
        assertFalse(d.isApplied());
        assertEquals(SearchIntent.KB, d.getIntent());
        assertEquals("fallback", d.getSource());
        assertNull(r.getIntent(), "失败不写 intent，避免污染 kb 缓存键");
    }

    @Test
    void unclassifiedResult_fallsBackKb() {
        newService(true);
        when(gateway.routeIntent(anyString(), isNull())).thenReturn(
            new PythonServiceGateway.IntentRouteResult(SearchIntent.KB, "llm_unavailable", false));
        SearchRequest r = req("随便问问");
        IntentRoutingService.Decision d = service.resolve(r);

        assertEquals(SearchIntent.KB, d.getIntent());
        assertEquals("fallback", d.getSource());
    }

    @Test
    void searchWeb_mapsResultsToHitsWithWebSource() {
        newService(true);
        when(webFacade.searchStructured(anyString(), eq("今天天气"))).thenReturn(List.of(
            new WebSearchResult("天气网", "晴 25℃", "https://weather.example/1"),
            new WebSearchResult("", "", "https://invalid") // 无效结果由 facade 过滤，这里防重复
        ));
        List<com.airag.domain.search.vo.SearchHitVO> hits = service.searchWeb("今天天气");

        assertEquals(2, hits.size());
        assertEquals("web:1", hits.get(0).getItemId());
        assertEquals("web", hits.get(0).getSourceType());
        assertEquals("https://weather.example/1", hits.get(0).getSourceUrl());
        assertEquals("web_search", hits.get(0).getChunkType());
    }

    @Test
    void searchWeb_emptyWhenNoProvider() {
        newService(true);
        when(webFacade.searchStructured(anyString(), anyString())).thenReturn(List.of());
        assertTrue(service.searchWeb("今天新闻").isEmpty());
    }
}
