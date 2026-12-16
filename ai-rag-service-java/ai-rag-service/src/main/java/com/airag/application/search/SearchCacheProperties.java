package com.airag.application.search;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索缓存配置。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1「配置」。</p>
 *
 * <p><b>默认关闭</b>是硬性要求：新能力上线时不能改变既有行为。灰度时按环境单独开启。</p>
 */
@Component
public class SearchCacheProperties {

    /** 总开关，默认 false。 */
    @Value("${rag.search.cache.enabled:false}")
    private boolean enabled;

    /** 缓存 TTL（秒），默认 300。取小值是为了让"漏掉的失效"最多错 5 分钟。 */
    @Value("${rag.search.cache.ttl-seconds:300}")
    private long ttlSeconds;

    /**
     * 允许缓存的最大 limit。超过则不缓存：limit 越大结果集越大，
     * 命中收益下降而内存占用上升，性价比较低。
     */
    @Value("${rag.search.cache.max-limit:50}")
    private int maxLimit;

    /**
     * 是否缓存带 filters/exclude/sortBy 的请求，默认 false。
     *
     * <p>放开会带来组合爆炸：filters 是任意 JSON，几乎每个请求都不同，
     * 命中率极低却占用大量内存，且这类条件与数据变更强相关、更容易失效。</p>
     */
    @Value("${rag.search.cache.cache-filtered-requests:false}")
    private boolean cacheFilteredRequests;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    public void setTtlSeconds(long ttlSeconds) {
        this.ttlSeconds = ttlSeconds;
    }

    public int getMaxLimit() {
        return maxLimit;
    }

    public void setMaxLimit(int maxLimit) {
        this.maxLimit = maxLimit;
    }

    public boolean isCacheFilteredRequests() {
        return cacheFilteredRequests;
    }

    public void setCacheFilteredRequests(boolean cacheFilteredRequests) {
        this.cacheFilteredRequests = cacheFilteredRequests;
    }
}
