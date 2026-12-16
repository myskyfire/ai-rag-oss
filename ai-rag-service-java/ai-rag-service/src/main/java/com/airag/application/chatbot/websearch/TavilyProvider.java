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

/** Tavily Search API（https://api.tavily.com/search）。 */
@Component
public class TavilyProvider extends AbstractHttpProvider {

    private static final String URL = "https://api.tavily.com/search";

    @Override
    public String type() { return "tavily"; }

    @Override
    public boolean requiresApiKey() { return true; }

    @Override
    protected HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults) {
        Map<String, Object> body = new HashMap<>();
        body.put("query", query);
        body.put("search_depth", "basic");
        body.put("max_results", Math.max(1, Math.min(maxResults, 10)));
        body.put("include_answer", false);
        body.put("include_raw_content", false);
        body.put("include_images", false);
        return HttpRequest.post(URL)
            .header("Authorization", "Bearer " + config.apiKey())
            .body(JSONUtil.toJsonStr(body));
    }

    @Override
    protected List<WebSearchResult> parseResults(String body, int maxResults) {
        JSONObject json = JSONUtil.parseObj(body);
        JSONArray results = json.getJSONArray("results");
        List<WebSearchResult> out = new ArrayList<>();
        if (results == null) {
            return out;
        }
        for (int i = 0; i < results.size(); i++) {
            JSONObject item = results.getJSONObject(i);
            out.add(new WebSearchResult(str(item, "title"), str(item, "content"), str(item, "url")));
        }
        return out;
    }
}
