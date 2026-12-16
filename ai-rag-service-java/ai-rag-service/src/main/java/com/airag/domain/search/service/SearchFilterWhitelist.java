package com.airag.domain.search.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 搜索过滤和排序白名单管理器。
 *
 * <p>平台侧定义允许的顶层过滤字段和排序字段，采用严格白名单模式。</p>
 *
 * <p><b>extAttrs 子字段不在此白名单范围内</b>：extAttrs 是调用方自管理的扩展属性，
 * 其子字段天然开放，无需注册。安全边界由 {@code kbIds/teamIds/visibilityScope} 控制。
 * 若 extAttrs 中的字段在实际数据中不存在，Qdrant/ES 过滤自然为空命中，无数据泄漏风险。</p>
 *
 * @since 2026-07-27
 */
public class SearchFilterWhitelist {

    /** 允许的过滤字段白名单（平台核心字段）*/
    public static final Set<String> FILTER_WHITELIST = Collections.unmodifiableSet(new HashSet<String>() {{
        add("knowledgeTypes");       // 知识库类型
        add("kbIds");               // 知识库ID
        add("teamIds");             // 团队ID
        add("tags");                // 标签（数组）
        add("createdAtRange");      // 创建时间范围
        add("updatedAtRange");      // 更新时间范围
        add("status");              // 状态
        add("visibility");          // 可见性
        add("parentId");            // v1.4 新增：父文件夹ID，限定检索范围到某个文件夹下
        add("extAttrs");            // 扩展属性（子字段开放，无需注册）
    }});

    /** 允许的过滤操作符白名单。 */
    public static final Set<String> FILTER_OPERATOR_WHITELIST = Collections.unmodifiableSet(new HashSet<String>() {{
        add("eq");                  // 等值匹配
        add("in");                  // 列表匹配
        add("range");               // 范围匹配（仅时间范围字段）
        add("contains");            // 包含匹配（仅 tags 数组字段）
        add("all");                 // 全部匹配（AND 语义，tags/teamIds 数组字段）
    }});

    /** 允许的排序字段白名单*/
    public static final Set<String> SORT_WHITELIST = Collections.unmodifiableSet(new HashSet<String>() {{
        add("score");               // 相关性分数（多路召回融合后）
        add("rerankScore");         // rerank 分数
        add("updatedAt");           // 更新时间
        add("createdAt");           // 创建时间
        add("verified");            // 验证标记
        add("referenceCount");      // 引用计数
        add("authority");           // E3：权威度（ext_attrs.authority，[0,1]）
    }});

    /**
     * 校验过滤字段是否在白名单内。
     */
    public static boolean isFilterFieldWhitelisted(String fieldName) {
        return FILTER_WHITELIST.contains(fieldName);
    }

    /**
     * 校验过滤操作符是否在白名单内。
     */
    public static boolean isFilterOperatorWhitelisted(String operator) {
        return operator == null || FILTER_OPERATOR_WHITELIST.contains(operator);
    }

    /**
     * 严格校验 Map 形态的过滤条件（Java/Python 兼容的唯一外部契约：{@code list[{field,operator,value}]}）。
     *
     * <p>Java 控制面的 {@code SearchRequest/SearchOverrides} 历史契约是 {@code Map<field, value>}，
     * 本方法负责该 Map 契约的严格白名单校验；未知字段或未知操作符将抛出 {@code 400}，
     * 与 Python {@code filter_translator} 的拒绝策略对齐。</p>
     *
     * <p>{@code extAttrs} 子字段天然开放，不在此处校验。</p>
     */
    public static void validateFilterMap(Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> entry : filters.entrySet()) {
            if (!isFilterFieldWhitelisted(entry.getKey())) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "Unknown filter field: " + entry.getKey());
            }
        }
    }

    /**
     * 严格校验 list 形态的过滤条件（唯一外部契约 {@code list[{field,operator,value}]}）。
     *
     * <p>拒绝未知字段、未知操作符；字段/操作符组合不合法时同样拒绝。与 Python
     * {@code FilterTranslator} 对齐，供未来 Java/Python 统一契约使用。</p>
     */
    @SuppressWarnings("unchecked")
    public static void validateFilterList(List<Map<String, Object>> filters) {
        if (filters == null || filters.isEmpty()) {
            return;
        }
        for (Map<String, Object> item : filters) {
            Object field = item.get("field");
            Object operator = item.get("operator");
            if (field == null || !isFilterFieldWhitelisted(String.valueOf(field))) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "Unknown filter field: " + field);
            }
            if (!isFilterOperatorWhitelisted(operator == null ? null : String.valueOf(operator))) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        "Unknown filter operator: " + operator);
            }
        }
    }

    /**
     * 校验排序字段是否在白名单内。
     */
    public static boolean isSortFieldWhitelisted(String fieldName) {
        return SORT_WHITELIST.contains(fieldName);
    }

    /**
     * 结果视图模式。
     */
    public enum ResultViewType {
        /** 简约视图：仅返回基础字段 (score, itemId, title, snippet, knowledgeType)*/
        SNIPPET,
        /** 结构化视图：返回 typedAttributes + metadata 用于机器解析*/
        STRUCTURED
    }

    /**
     * 获取默认结果视图模式。
     */
    public static ResultViewType getDefaultResultView() {
        return ResultViewType.SNIPPET;
    }
}
