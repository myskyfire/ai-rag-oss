package com.airag.application.chatbot.websearch;

import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Google Custom Search JSON API（需 API Key +  programmable search engine ID）。 */
@Component
public class GoogleProvider extends AbstractHttpProvider {

    private static final String URL = "https://www.googleapis.com/customsearch/v1";

    @Override
    public String type() { return "google"; }

    @Override
    public boolean requiresApiKey() { return true; }

    @Override
    protected HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults) {
        if (StrUtil.isBlank(config.engineId())) {
            throw new IllegalStateException("Google CSE 未配置 engine_id");
        }
        Map<String, Object> params = new HashMap<>();
        params.put("key", config.apiKey());
        params.put("cx", config.engineId());
        params.put("q", query);
        params.put("num", Math.max(1, Math.min(maxResults, 10)));
        return HttpRequest.get(URL).form(params);
    }

    @Override
    protected List<WebSearchResult> parseResults(String body, int maxResults) {
        JSONObject json = JSONUtil.parseObj(body);
        JSONArray items = json.getJSONArray("items");
        List<WebSearchResult> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (int i = 0; i < items.size(); i++) {
            JSONObject item = items.getJSONObject(i);
            out.add(new WebSearchResult(str(item, "title"), str(item, "snippet"), str(item, "link")));
        }
        return out;
    }

    @Override
    public boolean test(WebSearchConfig config) {
        return !StrUtil.isBlank(config.engineId()) && super.test(config);
    }
}
