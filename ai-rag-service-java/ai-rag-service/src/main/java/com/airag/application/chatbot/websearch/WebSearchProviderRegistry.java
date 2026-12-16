package com.airag.application.chatbot.websearch;

import com.airag.extension.ExtensionRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Provider 工厂注册表（参考 WeKnora 的 registry.Register/CreateProvider）。
 *
 * <p>新增引擎只需实现 {@link WebSearchProvider} 并给出 type，框架自动发现：
 * 工程内加 {@code @Component}（编译进主线），或打成 jar 用 SPI 声明（零改主线）。</p>
 *
 * <p>发现逻辑委托给通用 {@link ExtensionRegistry}，本类只负责管理页所需的类型元信息。
 * 内置引擎的展示文案保留在此；外部 SPI 引擎若未登记文案，用通用描述兜底，保证仍可选中。</p>
 */
@Component
public class WebSearchProviderRegistry {

    /** 内置引擎的展示元信息（type → 名称/凭据要求/说明）。外部引擎可覆盖或走兜底。 */
    private static final Map<String, ProviderTypeInfo> BUILTIN_META = new LinkedHashMap<>();

    static {
        BUILTIN_META.put("tavily", new ProviderTypeInfo("tavily", "Tavily", true, false, "专为 LLM 设计的搜索 API，免费额度约 1000 次/月"));
        BUILTIN_META.put("searxng", new ProviderTypeInfo("searxng", "SearXNG", false, true, "自托管元搜索，需自建实例并开启 JSON 输出"));
        BUILTIN_META.put("bing", new ProviderTypeInfo("bing", "Bing", true, false, "微软 Bing Web Search API v7"));
        BUILTIN_META.put("google", new ProviderTypeInfo("google", "Google CSE", true, false, "Google 自定义搜索，需 API Key + Engine ID"));
        BUILTIN_META.put("duckduckgo", new ProviderTypeInfo("duckduckgo", "DuckDuckGo", false, false, "免 Key，抓取 HTML 结果，稳定性一般"));
        BUILTIN_META.put("zhipu", new ProviderTypeInfo("zhipu", "智谱搜索", true, false, "智谱 AI 联网搜索 search_std"));
    }

    private final ExtensionRegistry<WebSearchProvider> registry;

    public WebSearchProviderRegistry(List<WebSearchProvider> beans) {
        this.registry = new ExtensionRegistry<>(WebSearchProvider.class, beans);
    }

    public WebSearchProvider get(String type) {
        return registry.get(type);
    }

    /** 管理页下拉用：所有可用引擎的类型信息（内置文案 + 外部 SPI 兜底）。 */
    public List<ProviderTypeInfo> listTypes() {
        Map<String, ProviderTypeInfo> result = new LinkedHashMap<>();
        for (String type : registry.types()) {
            ProviderTypeInfo meta = BUILTIN_META.get(type);
            if (meta != null) {
                result.put(type, meta);
            } else {
                WebSearchProvider provider = registry.get(type);
                boolean needsKey = provider != null && provider.requiresApiKey();
                result.put(type, new ProviderTypeInfo(type, type, needsKey, false,
                        "外部扩展 Provider（" + registry.sourceOf(type) + "）"));
            }
        }
        return new ArrayList<>(result.values());
    }

    /** 诊断用：暴露底层注册表（type → 实现类+来源）。 */
    public Map<String, String> describeExtensions() {
        return registry.describe();
    }

    /** 引擎类型元信息，供前端动态渲染表单。 */
    public record ProviderTypeInfo(String type, String name, boolean requiresApiKey,
                                   boolean requiresBaseUrl, String description) {
    }
}
