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

/** SearXNG 自托管元搜索（需实例开启 JSON 输出：search.formats=[json]）。 */
@Component
public class SearXngProvider extends AbstractHttpProvider {

    @Override
    public String type() { return "searxng"; }

    @Override
    public boolean requiresApiKey() { return false; }

    @Override
    protected HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults) {
        String base = config.baseUrl();
        if (StrUtil.isBlank(base)) {
            throw new IllegalStateException("SearXNG 未配置 base_url");
        }
        String url = base.endsWith("/") ? base + "search" : base + "/search";
        Map<String, Object> params = new HashMap<>();
        params.put("q", query);
        params.put("format", "json");
        params.put("language", "all");
        params.put("safesearch", 0);
        return HttpRequest.get(url).form(params);
    }

    @Override
    protected List<WebSearchResult> parseResults(String body, int maxResults) {
        JSONObject json;
        try {
            json = JSONUtil.parseObj(body);
        } catch (Exception e) {
            throw new IllegalStateException("SearXNG 返回的不是 JSON，请确认实例已开启 format=json："
                + abbreviate(body));
        }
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

    /** SearXNG base_url 必须是 http/https，防止被配置成内网探测地址时可在此扩展白名单。 */
    @Override
    public boolean test(WebSearchConfig config) {
        String base = config.baseUrl();
        if (StrUtil.isBlank(base) || !(base.startsWith("http://") || base.startsWith("https://"))) {
            return false;
        }
        return super.test(config);
    }
}
