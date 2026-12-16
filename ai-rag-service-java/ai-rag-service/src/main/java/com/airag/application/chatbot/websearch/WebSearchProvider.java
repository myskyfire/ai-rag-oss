package com.airag.application.chatbot.websearch;

import com.airag.extension.ExtensionPoint;
import java.util.List;

/**
 * 联网搜索 Provider 接口（参考 WeKnora 的 WebSearchProvider 抽象）。
 *
 * <p>每个引擎实现一个 Provider，运行时由工厂按配置实例化。
 * 所有实现统一返回标题+摘要+链接，向上不抛异常——失败写进 error 由调用方决定如何呈现。</p>
 *
 * <p>L2 扩展：继承 {@link ExtensionPoint}，外部 jar 只要实现本接口并在
 * {@code META-INF/services/com.airag.application.chatbot.websearch.WebSearchProvider}
 * 中声明，即可零改主线接入新搜索引擎。</p>
 */
public interface WebSearchProvider extends ExtensionPoint {

    /** 引擎类型标识：tavily / searxng / bing / google / duckduckgo / zhipu */
    String type();

    /** 该引擎是否必须配置 API Key（duckduckgo / searxng 为 false）。 */
    boolean requiresApiKey();

    /** 执行搜索；失败时返回含错误说明的单条结果或直接抛 WebSearchException。 */
    List<WebSearchResult> search(WebSearchConfig config, String query, int maxResults);

    /** 探测连通性/配置是否有效，用于管理页"测试连接"。 */
    default boolean test(WebSearchConfig config) {
        try {
            return !search(config, "test", 1).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** 执行时的配置快照：密钥、自托管地址、Google CSE 的 engineId。 */
    interface WebSearchConfig {
        String apiKey();
        String baseUrl();
        String engineId();
        int timeoutMs();
    }
}
