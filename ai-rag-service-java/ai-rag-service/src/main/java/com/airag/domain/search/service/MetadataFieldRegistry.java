package com.airag.domain.search.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 检索元数据能力注册中心。
 *
 * <p>对外提供检索筛选/排序能力的受控清单，供前端动态渲染筛选器，并与
 * {@link SearchFilterWhitelist} 保持单一事实源：字段名必须与 {@code FILTER_WHITELIST}
 * 完全一致，操作符必须与 {@code FILTER_OPERATOR_WHITELIST} 一致。</p>
 *
 * <p>本注册表是<b>静态受控清单</b>（非数据库表），字段/操作符/类型均在平台侧固化；
 * {@code extAttrs} 子字段仍为调用方自管理开放，仅提供推荐标准键，无需注册。</p>
 */
@Component
public class MetadataFieldRegistry {

    /** 过滤字段能力清单：字段名 + 类型 + 支持的 operator。 */
    public List<Map<String, Object>> buildFilterCapabilities() {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(field("knowledgeTypes", "array<string>", List.of("in"), "知识库类型"));
        fields.add(field("kbIds", "array<string>", List.of("in", "eq"), "知识库 ID"));
        fields.add(field("teamIds", "array<string>", List.of("in"), "团队 ID"));
        fields.add(field("tags", "array<string>", List.of("in", "contains", "all"), "标签（in=或/all=与/contains=单值）"));
        fields.add(field("status", "string", List.of("eq"), "状态"));
        fields.add(field("visibility", "string", List.of("eq"), "可见性"));
        fields.add(field("parentId", "string", List.of("eq"), "父文件夹 ID"));
        fields.add(field("createdAtRange", "object", List.of("range"), "创建时间范围"));
        fields.add(field("updatedAtRange", "object", List.of("range"), "更新时间范围"));
        fields.add(field("extAttrs", "object", List.of("eq", "in"), "业务扩展属性（子字段开放）"));
        return fields;
    }

    /** 排序字段能力清单。 */
    public List<Map<String, Object>> buildSortCapabilities() {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(sort("score", "相关性得分"));
        fields.add(sort("rerankScore", "ReRank 得分"));
        fields.add(sort("updatedAt", "更新时间"));
        fields.add(sort("createdAt", "创建时间"));
        fields.add(sort("verified", "验证标记"));
        fields.add(sort("referenceCount", "引用计数"));
        fields.add(sort("authority", "权威度（ext_attrs.authority，[0,1]）"));
        return fields;
    }

    /**
     * 汇总能力清单，供 {@code GET /rag/metadata/capabilities} 返回。
     */
    public Map<String, Object> buildCapabilities() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filterFields", buildFilterCapabilities());
        result.put("sortFields", buildSortCapabilities());
        result.put("operators", SearchFilterWhitelist.FILTER_OPERATOR_WHITELIST);
        result.put("extAttrStandardKeys", extAttrStandardKeys());
        result.put("strictRejectUnknown", true);
        return result;
    }

    private Map<String, Object> field(String name, String type, List<String> operators, String label) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("field", name);
        item.put("type", type);
        item.put("operators", operators);
        item.put("label", label);
        return item;
    }

    private Map<String, Object> sort(String field, String label) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("field", field);
        item.put("label", label);
        return item;
    }

    private List<String> extAttrStandardKeys() {
        return List.of("systemCode", "docClass", "traceId", "version", "versionStatus", "function", "page",
                "owner", "authority");
    }
}
