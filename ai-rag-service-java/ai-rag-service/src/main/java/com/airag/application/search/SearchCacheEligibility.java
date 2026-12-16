package com.airag.application.search;

import com.airag.domain.search.dto.SearchRequest;
import org.springframework.stereotype.Component;

/**
 * 检索缓存可用性判定。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1「不做缓存的部分」。</p>
 *
 * <p><b>为什么把判定单独抽出来</b>：缓存最危险的失败不是"没命中"，而是"缓存了不该缓存的东西"。
 * 把边界条件集中在一个可单测的类里，比散落在 SearchUseCase 的 if 里可靠得多。</p>
 *
 * <p><b>默认不缓存的情况</b>：</p>
 * <ul>
 *   <li>开关关闭（默认）</li>
 *   <li>带 filters / exclude / sortBy：组合爆炸，命中率低、易失效，留开关放开</li>
 *   <li>limit 超过上限：结果集体积大，内存不划算</li>
 *   <li>声明式关系扩展启用：结果依赖图库实时状态，跨库一致性无法用版本号表达</li>
 *   <li>query 为空</li>
 * </ul>
 */
@Component
public class SearchCacheEligibility {

    private final SearchCacheProperties properties;

    public SearchCacheEligibility(SearchCacheProperties properties) {
        this.properties = properties;
    }

    /**
     * 判断本次请求是否允许使用缓存。
     *
     * @param request 检索请求（已完成 knowledgeBaseIds 归一化）
     * @return {@code true} 表示可以读/写缓存
     */
    public boolean isCacheable(SearchRequest request) {
        if (!properties.isEnabled() || request == null) {
            return false;
        }
        if (request.getQuery() == null || request.getQuery().isBlank()) {
            return false;
        }
        int limit = request.getLimit() == null ? 20 : request.getLimit();
        if (limit > properties.getMaxLimit()) {
            return false;
        }
        if (request.getRelationshipExpansion() != null
                && Boolean.TRUE.equals(request.getRelationshipExpansion().getEnabled())) {
            return false;
        }
        if (!properties.isCacheFilteredRequests()) {
            boolean hasFilters = request.getFilters() != null && !request.getFilters().isEmpty();
            boolean hasExclude = request.getExclude() != null && !request.getExclude().isEmpty();
            boolean hasSort = request.getSortBy() != null && !request.getSortBy().isEmpty();
            if (hasFilters || hasExclude || hasSort) {
                return false;
            }
        }
        return true;
    }
}
