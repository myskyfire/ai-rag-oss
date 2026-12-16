package com.airag.application.chatbot.websearch;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * DuckDuckGo HTML 搜索（免 API Key）。
 *
 * <p>抓取 html.duckduckgo.com 的结果页，用正则提取标题/链接/摘要。
 * HTML 结构变化时解析可能失效，届时可切换其他 provider；这是免 key 方案的成本。</p>
 */
@Component
public class DuckDuckGoProvider implements WebSearchProvider {

    private static final String URL = "https://html.duckduckgo.com/html/";
    private static final Pattern RESULT_BLOCK = Pattern.compile(
        "<div[^>]*class=[\"']result[^\"']*[\"'][^>]*>(.*?)</div>\\s*</div>",
        Pattern.DOTALL);
    private static final Pattern TITLE = Pattern.compile(
        "<a[^>]*class=[\"']result__a[\"'][^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
        Pattern.DOTALL);
    private static final Pattern SNIPPET = Pattern.compile(
        "<a[^>]*class=[\"']result__snippet[\"'][^>]*>(.*?)</a>",
        Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");

    @Override
    public String type() { return "duckduckgo"; }

    @Override
    public boolean requiresApiKey() { return false; }

    @Override
    public List<WebSearchResult> search(WebSearchConfig config, String query, int maxResults) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        Map<String, Object> params = new HashMap<>();
        params.put("q", query);
        try (HttpResponse resp = HttpRequest.post(URL)
                .header("User-Agent", "Mozilla/5.0 (compatible; AiRagBot/1.0)")
                .form(params)
                .timeout(config.timeoutMs())
                .execute()) {
            if (resp.getStatus() != 200) {
                throw new IllegalStateException("DuckDuckGo 搜索失败：HTTP " + resp.getStatus());
            }
            return parseHtml(resp.body(), maxResults);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("DuckDuckGo 搜索失败：" + e.getMessage(), e);
        }
    }

    /** 解析 DuckDuckGo HTML 结果，供单测直接调用。 */
    List<WebSearchResult> parseHtml(String html, int maxResults) {
        List<WebSearchResult> out = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return out;
        }
        // DDG 一个结果包裹在 class="result results_links ..." 的 div 中；
        // 用更宽松的切分：按 result__a 锚点逐个提取标题，再在其后窗口找摘要。
        Matcher titleMatcher = TITLE.matcher(html);
        int count = 0;
        while (titleMatcher.find() && count < maxResults) {
            String rawHref = titleMatcher.group(1);
            String title = clean(titleMatcher.group(2));
            String url = decodeDdgUrl(rawHref);
            String snippet = "";
            int end = Math.min(html.length(), titleMatcher.end() + 1500);
            Matcher snippetMatcher = SNIPPET.matcher(html.substring(titleMatcher.end(), end));
            if (snippetMatcher.find()) {
                snippet = clean(snippetMatcher.group(1));
            }
            WebSearchResult r = new WebSearchResult(title, snippet, url);
            if (r.isValid()) {
                out.add(r);
                count++;
            }
        }
        return out;
    }

    private static String decodeDdgUrl(String href) {
        if (href == null) {
            return "";
        }
        String value = unescape(href);
        // DDG 跳转链接形如 //duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com
        int uddg = value.indexOf("uddg=");
        if (uddg >= 0) {
            String encoded = value.substring(uddg + 5);
            int amp = encoded.indexOf('&');
            if (amp >= 0) {
                encoded = encoded.substring(0, amp);
            }
            try {
                return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
            } catch (Exception e) {
                return encoded;
            }
        }
        if (value.startsWith("//")) {
            return "https:" + value;
        }
        return value;
    }

    private static String clean(String html) {
        if (html == null) {
            return "";
        }
        String text = TAG.matcher(html).replaceAll(" ");
        text = unescape(text);
        return text.replaceAll("\\s+", " ").trim();
    }

    /** 最小 HTML 实体解码，覆盖 DDG 常见的几个实体，避免引入 Jsoup 依赖。 */
    private static String unescape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ");
    }
}
