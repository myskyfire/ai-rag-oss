package com.example.airag.extension;

import com.airag.application.chatbot.websearch.WebSearchProvider;
import com.airag.application.chatbot.websearch.WebSearchResult;
import java.util.List;

/**
 * 示例：外部联网搜索 Provider（L2 扩展点，零改主线）。
 *
 * <p>接入方式：把本类打成 jar，放入 classpath，并在
 * {@code META-INF/services/com.airag.application.chatbot.websearch.WebSearchProvider}
 * 中声明本类全限定名（见本目录 resources）。启动后 {@code WebSearchProviderRegistry}
 * 会自动发现 type="example-search"，管理页下拉出现该引擎。</p>
 */
public class ExampleSearchProvider implements WebSearchProvider {

    @Override
    public String type() {
        return "example-search";
    }

    @Override
    public boolean requiresApiKey() {
        return true;
    }

    @Override
    public List<WebSearchResult> search(WebSearchConfig config, String query, int maxResults) {
        // 示例：实际接入你的搜索 API，统一返回标题/摘要/链接。
        // WebSearchResult 的构造方式请参考主线任一内置 Provider（如 TavilyProvider）。
        throw new UnsupportedOperationException("请替换为你的搜索实现");
    }
}
