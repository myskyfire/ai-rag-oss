package com.airag.application.chatbot.websearch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;

class WebSearchProviderTest {

    @Test
    void registry_listsAllSixTypes() {
        WebSearchProviderRegistry registry = new WebSearchProviderRegistry(List.of(
            new TavilyProvider(), new SearXngProvider(), new BingProvider(),
            new GoogleProvider(), new DuckDuckGoProvider(), new ZhipuProvider()));
        assertEquals(6, registry.listTypes().size());
        assertTrue(registry.get("tavily") instanceof TavilyProvider);
        assertTrue(registry.get("SEARXNG") instanceof SearXngProvider);
        assertFalse(registry.get("duckduckgo").requiresApiKey());
        assertTrue(registry.get("tavily").requiresApiKey());
    }

    @Test
    void tavilyParsesResults() throws Exception {
        AbstractHttpProvider p = new TavilyProvider();
        String json = "{\"results\":[{\"title\":\"T1\",\"content\":\"C1\",\"url\":\"https://a\"},"
            + "{\"title\":\"T2\",\"content\":\"C2\",\"url\":\"https://b\"}]}";
        List<WebSearchResult> r = invokeParse(p, json);
        assertEquals(2, r.size());
        assertEquals("T1", r.get(0).getTitle());
        assertEquals("C1", r.get(0).getSnippet());
        assertEquals("https://b", r.get(1).getUrl());
    }

    @Test
    void searxngParsesResults() throws Exception {
        AbstractHttpProvider p = new SearXngProvider();
        String json = "{\"results\":[{\"title\":\"S1\",\"content\":\"SC\",\"url\":\"https://s\"}]}";
        List<WebSearchResult> r = invokeParse(p, json);
        assertEquals(1, r.size());
        assertEquals("S1", r.get(0).getTitle());
    }

    @Test
    void bingParsesResults() throws Exception {
        AbstractHttpProvider p = new BingProvider();
        String json = "{\"webPages\":{\"value\":[{\"name\":\"B1\",\"snippet\":\"BS\",\"url\":\"https://b\"}]}}";
        List<WebSearchResult> r = invokeParse(p, json);
        assertEquals(1, r.size());
        assertEquals("B1", r.get(0).getTitle());
        assertEquals("BS", r.get(0).getSnippet());
    }

    @Test
    void googleParsesResults() throws Exception {
        AbstractHttpProvider p = new GoogleProvider();
        String json = "{\"items\":[{\"title\":\"G1\",\"snippet\":\"GS\",\"link\":\"https://g\"}]}";
        List<WebSearchResult> r = invokeParse(p, json);
        assertEquals(1, r.size());
        assertEquals("https://g", r.get(0).getUrl());
    }

    @Test
    void zhipuParsesResults() throws Exception {
        AbstractHttpProvider p = new ZhipuProvider();
        String json = "{\"search_result\":[{\"title\":\"Z1\",\"content\":\"ZC\",\"url\":\"https://z\"}]}";
        List<WebSearchResult> r = invokeParse(p, json);
        assertEquals(1, r.size());
        assertEquals("Z1", r.get(0).getTitle());
    }

    @Test
    void duckduckgoParsesHtml() {
        String html = "<a class=\"result__a\" href=\"//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com\">标题一</a>"
            + "<a class=\"result__snippet\">摘要内容</a>";
        List<WebSearchResult> r = new DuckDuckGoProvider().parseHtml(html, 5);
        assertEquals(1, r.size());
        assertEquals("标题一", r.get(0).getTitle());
        assertEquals("https://example.com", r.get(0).getUrl());
    }

    @Test
    void externalProviderAppearsInDropdownWithoutMainlineChange() {
        WebSearchProvider custom = new WebSearchProvider() {
            @Override
            public String type() {
                return "my-company-search";
            }

            @Override
            public boolean requiresApiKey() {
                return true;
            }

            @Override
            public List<WebSearchResult> search(WebSearchConfig config, String query, int maxResults) {
                return List.of();
            }
        };
        WebSearchProviderRegistry registry = new WebSearchProviderRegistry(List.of(
                new TavilyProvider(), new SearXngProvider(), new BingProvider(),
                new GoogleProvider(), new DuckDuckGoProvider(), new ZhipuProvider(), custom));

        assertEquals(7, registry.listTypes().size(), "外部实现应自动出现在下拉，无需改注册表代码");
        assertTrue(registry.listTypes().stream()
                .anyMatch(t -> t.type().equals("my-company-search") && t.description().contains("外部扩展")));
        assertTrue(registry.get("MY-COMPANY-SEARCH") == custom);
    }

    @SuppressWarnings("unchecked")
    private List<WebSearchResult> invokeParse(AbstractHttpProvider p, String json) throws Exception {
        Method m = AbstractHttpProvider.class.getDeclaredMethod("parseResults", String.class, int.class);
        m.setAccessible(true);
        return (List<WebSearchResult>) m.invoke(p, json, 5);
    }
}
