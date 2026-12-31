package com.airag.application.search;

import com.airag.domain.search.dto.SearchRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 检索参数快照：把 {@link SearchRequest} 里"会影响结果集"的参数抽成稳定 Map，供缓存键哈希。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1「paramsHash」。</p>
 *
 * <p><b>关键点：只放影响结果的参数</b>。少放一个 → 不同请求共用缓存 → 返回错误结果；
 * 多放一个（如纯展示字段）→ 命中率下降但不至于出错。两者取舍上宁多勿少，
 * 但也不要塞入与结果无关的字段（如 traceId），否则缓存永不命中。</p>
 *
 * <p>以下参数<b>故意不参与</b>：</p>
 * <ul>
 *   <li>{@code knowledgeBaseCodes}：已在 SearchUseCase 里归一化成 knowledgeBaseIds，
 *       而且 kbScope 单独作为键的一段，重复计入会让人误以为 codes 顺序敏感。</li>
 *   <li>{@code filters/exclude}：默认不缓存这类请求，只有开关放开才走到这里，
 *       此时参与哈希于下方。</li>
 * </ul>
 */
@Component
public class SearchParamsSnapshot {

    /**
     * 生成参数快照。返回 {@link LinkedHashMap} 保证遍历顺序稳定。
     *
     * @param request 已完成 knowledgeBaseIds 归一化的请求
     */
    public Map<String, Object> of(SearchRequest request) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("searchMode", request.getSearchMode());
        params.put("searchIntent", request.getSearchIntent());
        // 查询档位影响候选集合与排序，必须参与缓存键，否则 L0/L2 会互相污染缓存
        params.put("queryMode", request.getQueryMode());
        // §12 意图档位决定检索来源（chat 跳过 / kb 知识库 / web 联网），
        // 必须参与缓存键，否则 chat/web 结果会污染 kb 缓存
        params.put("intent", request.getIntent());
        // 融合策略改变排序结果，必须参与缓存键，否则 weighted/rrf 会互相污染缓存
        params.put("fusionStrategy", request.getFusionStrategy());
        params.put("limit", request.getLimit());
        params.put("needRerank", request.getNeedRerank());
        // HyDE 改变向量召回的 embedding 输入，必须参与缓存键，避免开关两态污染缓存
        params.put("enableHyde", request.getEnableHyde());
        params.put("vectorTopK", request.getVectorTopK());
        params.put("bm25TopK", request.getBm25TopK());
        params.put("titleTopK", request.getTitleTopK());
        params.put("entityTopK", request.getEntityTopK());
        params.put("tagTopK", request.getTagTopK());
        params.put("rerankTopN", request.getRerankTopN());
        params.put("vectorWeight", request.getVectorWeight());
        params.put("bm25Weight", request.getBm25Weight());
        params.put("titleWeight", request.getTitleWeight());
        params.put("entityWeight", request.getEntityWeight());
        params.put("tagWeight", request.getTagWeight());
        params.put("scoreThreshold", request.getScoreThreshold());
        params.put("resultView", request.getResultView());
        params.put("returnFields", stableList(request.getReturnFields()));
        params.put("contextWindow", request.getContextWindow());
        params.put("freshnessPreset", request.getFreshnessPreset());
        params.put("minFreshness", request.getMinFreshness());
        // 影响结果集：includeArchived 决定归档条目是否出现，必须参与缓存键
        params.put("includeArchived", request.getIncludeArchived());
        params.put("itemIds", stableList(request.getItemIds()));
        params.put("filters", stableFilterMap(request.getFilters()));
        params.put("exclude", stableFilterMap(request.getExclude()));
        params.put("sortBy", stableSort(request.getSortBy()));
        return params;
    }

    /**
     * 列表归一化：元素排序后拼接。
     *
     * <p>{@code returnFields} / {@code itemIds} 语义上是集合，顺序不影响结果，
     * 但不同调用方可能传不同顺序。不归一化会导致同一请求算出不同键，缓存形同失效。</p>
     */
    private String stableList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<String> copy = new ArrayList<>(values);
        copy.removeIf(java.util.Objects::isNull);
        copy.sort(Comparator.naturalOrder());
        return String.join(",", copy);
    }

    /**
     * filter Map 归一化：按 key 排序后拼接 k=v。
     */
    private String stableFilterMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        List<String> keys = new ArrayList<>(map.keySet());
        keys.sort(Comparator.naturalOrder());
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(key).append('=').append(String.valueOf(map.get(key)));
        }
        return sb.toString();
    }

    private String stableSort(List<SearchRequest.SortByItem> sortBy) {
        if (sortBy == null || sortBy.isEmpty()) {
            return null;
        }
        // 排序顺序本身有语义，不能重排，只做线性序列化
        StringBuilder sb = new StringBuilder();
        for (SearchRequest.SortByItem item : sortBy) {
            if (item == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(item.getField()).append(':').append(item.getOrder());
        }
        return sb.toString();
    }
}
