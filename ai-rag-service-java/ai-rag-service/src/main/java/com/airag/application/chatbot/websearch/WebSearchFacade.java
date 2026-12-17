package com.airag.application.chatbot.websearch;

import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.WebSearchProviderEntity;
import com.airag.infrastructure.repository.WebSearchProviderRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 联网搜索门面：从 DB 读取用户默认 Provider，解密配置，委托对应引擎执行，
 * 并把结果格式化成可注入 Prompt 的文本。
 *
 * <p>取代早期绑死 Tavily 的 WebSearchService——现在引擎完全由配置决定，
 * 新增引擎只需实现接口并注册，Agent 侧零改动。</p>
 */
@Service
public class WebSearchFacade {

    private static final Logger log = LoggerFactory.getLogger(WebSearchFacade.class);

    private final WebSearchProviderRepository repository;
    private final WebSearchProviderRegistry registry;
    private final ApiKeyResolver apiKeyResolver;

    @Value("${rag.chatbot.web-search.timeout-ms:15000}")
    private int timeoutMs;

    public WebSearchFacade(WebSearchProviderRepository repository,
                           WebSearchProviderRegistry registry,
                           ApiKeyResolver apiKeyResolver) {
        this.repository = repository;
        this.registry = registry;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** 是否至少配置了一个可用 Provider。 */
    public boolean isConfigured(String userId) {
        return repository.findDefault(userId) != null;
    }

    /**
     * 按用户默认 Provider 执行搜索，返回注入 Prompt 的文本。
     * 全链路不抛异常：任何失败都返回可读提示，由 LLM 转述给用户。
     */
    public String search(String userId, String query) {
        WebSearchProviderEntity entity = repository.findDefault(userId);
        if (entity == null) {
            return "联网搜索尚未配置：请在「联网搜索」设置页新增一个搜索引擎并设为默认。";
        }
        if (query == null || query.isBlank()) {
            return "搜索关键词为空，无法联网搜索。";
        }
        WebSearchProvider provider = registry.get(entity.getProviderType());
        if (provider == null) {
            return "联网搜索失败：未知引擎类型 " + entity.getProviderType() + "，请重新配置。";
        }

        WebSearchProvider.WebSearchConfig config = toConfig(entity);
        if (provider.requiresApiKey() && (config.apiKey() == null || config.apiKey().isBlank())) {
            return "联网搜索失败：" + entity.getName() + " 未配置 API Key，请在设置页补全。";
        }

        int maxResults = entity.getMaxResults() != null
            ? Math.max(1, Math.min(entity.getMaxResults(), 10)) : 5;
        try {
            List<WebSearchResult> results = provider.search(config, query, maxResults);
            if (results == null || results.isEmpty()) {
                return "联网搜索未找到相关结果。";
            }
            return formatResults(results);
        } catch (Exception e) {
            log.warn("【联网搜索】失败 | userId={} provider={} type={} msg={}",
                userId, entity.getProviderId(), entity.getProviderType(), e.getMessage());
            return "联网搜索失败：" + e.getMessage();
        }
    }

    /**
     * 统一意图路由 web 档入口：返回结构化联网结果，供检索/问答链路转成上下文命中。
     *
     * <p>完全复用上面的 Provider 注册表与用户级配置（Tavily/Bing/Google/SearXng/DuckDuckGo/智谱），
     * 不新建联网客户端。全链路不抛异常：未配置/失败均返回空列表，由调用方按 kb 档回退。</p>
     */
    public java.util.List<WebSearchResult> searchStructured(String userId, String query) {
        if (query == null || query.isBlank()) {
            return java.util.List.of();
        }
        WebSearchProviderEntity entity = repository.findDefault(userId);
        if (entity == null) {
            log.warn("【联网搜索·意图路由】未配置默认 Provider | userId={}", userId);
            return java.util.List.of();
        }
        WebSearchProvider provider = registry.get(entity.getProviderType());
        if (provider == null) {
            return java.util.List.of();
        }
        WebSearchProvider.WebSearchConfig config = toConfig(entity);
        if (provider.requiresApiKey() && (config.apiKey() == null || config.apiKey().isBlank())) {
            return java.util.List.of();
        }
        int maxResults = entity.getMaxResults() != null
            ? Math.max(1, Math.min(entity.getMaxResults(), 10)) : 5;
        try {
            List<WebSearchResult> results = provider.search(config, query, maxResults);
            if (results == null || results.isEmpty()) {
                return java.util.List.of();
            }
            return results.stream().filter(WebSearchResult::isValid).toList();
        } catch (Exception e) {
            log.warn("【联网搜索·意图路由】失败 | userId={} provider={} msg={}",
                userId, entity.getProviderId(), e.getMessage());
            return java.util.List.of();
        }
    }

    /** 测试指定实例的连通性（管理页用）。 */
    public boolean test(String userId, String providerId) {
        WebSearchProviderEntity entity = repository.findByProviderId(userId, providerId);
        if (entity == null) {
            return false;
        }
        WebSearchProvider provider = registry.get(entity.getProviderType());
        if (provider == null) {
            return false;
        }
        try {
            return provider.test(toConfig(entity));
        } catch (Exception e) {
            log.warn("【联网搜索】测试连接失败 | provider={} msg={}", providerId, e.getMessage());
            return false;
        }
    }

    /** 用未落库的原始参数测试（新增前的"测试连接"）。 */
    public boolean testRaw(String type, String apiKeyPlain, String baseUrl, String engineId) {
        WebSearchProvider provider = registry.get(type);
        if (provider == null) {
            return false;
        }
        try {
            return provider.test(new ImmutableConfig(apiKeyPlain, baseUrl, engineId, timeoutMs));
        } catch (Exception e) {
            return false;
        }
    }

    /** 把落库实体转成运行时配置（解密 api_key）。 */
    public WebSearchProvider.WebSearchConfig toConfig(WebSearchProviderEntity entity) {
        String key = entity.getApiKeyCipher() == null ? "" : apiKeyResolver.resolve(entity.getApiKeyCipher());
        return new ImmutableConfig(key, entity.getBaseUrl(), entity.getEngineId(), timeoutMs);
    }

    /** 格式化结果：标题 + 摘要 + 链接。 */
    private String formatResults(List<WebSearchResult> results) {
        StringBuilder sb = new StringBuilder("【联网搜索结果】\n");
        int i = 0;
        for (WebSearchResult r : results) {
            if (!r.isValid()) {
                continue;
            }
            i++;
            sb.append("[").append(i).append("] ").append(r.getTitle() == null ? "" : r.getTitle()).append("\n");
            if (r.getSnippet() != null && !r.getSnippet().isBlank()) {
                sb.append("摘要：").append(r.getSnippet()).append("\n");
            }
            if (r.getUrl() != null && !r.getUrl().isBlank()) {
                sb.append("链接：").append(r.getUrl()).append("\n");
            }
            sb.append("\n");
        }
        return i == 0 ? "联网搜索未找到有效结果。" : sb.toString().trim();
    }

    /** 运行时配置快照。 */
    private record ImmutableConfig(String apiKey, String baseUrl, String engineId, int timeoutMs)
        implements WebSearchProvider.WebSearchConfig {
        @Override public String apiKey() { return apiKey; }
        @Override public String baseUrl() { return baseUrl; }
        @Override public String engineId() { return engineId; }
        @Override public int timeoutMs() { return timeoutMs; }
    }
}
