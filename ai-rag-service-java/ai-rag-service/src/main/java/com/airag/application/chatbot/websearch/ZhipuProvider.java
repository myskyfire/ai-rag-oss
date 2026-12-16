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

/** 智谱 AI 搜索（https://open.bigmodel.cn/api/paas/v4/web_search）。 */
@Component
public class ZhipuProvider extends AbstractHttpProvider {

    private static final String URL = "https://open.bigmodel.cn/api/paas/v4/web_search";

    @Override
    public String type() { return "zhipu"; }

    @Override
    public boolean requiresApiKey() { return true; }

    @Override
    protected HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults) {
        Map<String, Object> body = new HashMap<>();
        body.put("search_query", query);
        body.put("search_engine", "search_std");
        body.put("count", Math.max(1, Math.min(maxResults, 10)));
        return HttpRequest.post(URL)
            .header("Authorization", "Bearer " + config.apiKey())
            .body(JSONUtil.toJsonStr(body));
    }

    @Override
    protected List<WebSearchResult> parseResults(String body, int maxResults) {
        JSONObject json = JSONUtil.parseObj(body);
        JSONArray results = json.getJSONArray("search_result");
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
