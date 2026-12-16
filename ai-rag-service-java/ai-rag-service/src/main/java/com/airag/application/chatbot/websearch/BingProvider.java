package com.airag.application.chatbot.websearch;

import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Bing Web Search API v7（https://api.bing.microsoft.com/v7.0/search）。 */
@Component
public class BingProvider extends AbstractHttpProvider {

    private static final String URL = "https://api.bing.microsoft.com/v7.0/search";

    @Override
    public String type() { return "bing"; }

    @Override
    public boolean requiresApiKey() { return true; }

    @Override
    protected HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults) {
        Map<String, Object> params = new HashMap<>();
        params.put("q", query);
        params.put("count", Math.max(1, Math.min(maxResults, 10)));
        params.put("textDecorations", false);
        return HttpRequest.get(URL)
            .header("Ocp-Apim-Subscription-Key", config.apiKey())
            .form(params);
    }

    @Override
    protected List<WebSearchResult> parseResults(String body, int maxResults) {
        JSONObject json = JSONUtil.parseObj(body);
        JSONObject webPages = json.getJSONObject("webPages");
        List<WebSearchResult> out = new ArrayList<>();
        if (webPages == null) {
            return out;
        }
        JSONArray values = webPages.getJSONArray("value");
        if (values == null) {
            return out;
        }
        for (int i = 0; i < values.size(); i++) {
            JSONObject item = values.getJSONObject(i);
            out.add(new WebSearchResult(str(item, "name"), str(item, "snippet"), str(item, "url")));
        }
        return out;
    }
}
