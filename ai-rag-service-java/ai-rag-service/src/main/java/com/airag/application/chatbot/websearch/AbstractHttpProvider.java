package com.airag.application.chatbot.websearch;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.Method;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** HTTP 型 Provider 公共基类：统一超时、状态码检查、错误抛出。 */
abstract class AbstractHttpProvider implements WebSearchProvider {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    /** 解析响应体为归一化结果；子类实现各自的 JSON 结构。 */
    protected abstract List<WebSearchResult> parseResults(String body, int maxResults);

    /** 构造 HTTP 请求（子类设置 URL / header / body）。 */
    protected abstract HttpRequest buildRequest(WebSearchConfig config, String query, int maxResults);

    @Override
    public List<WebSearchResult> search(WebSearchConfig config, String query, int maxResults) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        try (HttpResponse resp = buildRequest(config, query, maxResults)
                .timeout(config.timeoutMs())
                .execute()) {
            if (resp.getStatus() < 200 || resp.getStatus() >= 300) {
                String msg = "HTTP " + resp.getStatus();
                if (resp.getStatus() == 401 || resp.getStatus() == 403) {
                    msg += "（API Key 无效或无权限）";
                }
                throw new IllegalStateException("联网搜索失败：" + msg + " body=" + abbreviate(resp.body()));
            }
            List<WebSearchResult> results = parseResults(resp.body(), maxResults);
            List<WebSearchResult> valid = new ArrayList<>();
            for (WebSearchResult r : results) {
                if (r.isValid()) {
                    valid.add(r);
                    if (valid.size() >= maxResults) {
                        break;
                    }
                }
            }
            return valid;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("联网搜索失败：" + e.getMessage(), e);
        }
    }

    protected static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** 从 JSON 安全取字符串。 */
    protected static String str(JSONObject obj, String key) {
        Object v = obj.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** GET 请求快捷构造。 */
    protected static HttpRequest get(String url, Map<String, Object> queryParams) {
        return HttpRequest.get(url).form(queryParams);
    }
}
