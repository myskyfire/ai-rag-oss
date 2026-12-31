package com.airag.domain.search.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * ext_attrs 标准键的通用排序工具（verified / referenceCount 等）。
 *
 * <p>与 {@link AuthorityWeighting} 同一套约定：标准键存于 {@code ext_attrs} JSON，
 * 缺失或解析失败一律按 0 处理，不影响 score 作为二级排序的兜底语义。</p>
 */
public final class ExtAttrSortSupport {

    private ExtAttrSortSupport() {
    }

    /** 读取布尔标记（兼容 true / "true" / 1 / "1"）；缺失或不可解析返回 0。 */
    public static double readFlag(String extAttrsJson, String key) {
        Object value = readRaw(extAttrsJson, key);
        if (value instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0 ? 1.0 : 0.0;
        }
        if (value instanceof String s) {
            String t = s.trim().toLowerCase();
            if ("true".equals(t) || "1".equals(t)) {
                return 1.0;
            }
        }
        return 0.0;
    }

    /** 读取数值；缺失或不可解析返回 0。 */
    public static double readNumber(String extAttrsJson, String key) {
        Object value = readRaw(extAttrsJson, key);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                double d = Double.parseDouble(s.trim());
                return Double.isNaN(d) ? 0.0 : d;
            } catch (NumberFormatException ignored) {
                return 0.0;
            }
        }
        return 0.0;
    }

    private static Object readRaw(String extAttrsJson, String key) {
        if (extAttrsJson == null || extAttrsJson.isBlank() || key == null) {
            return null;
        }
        try {
            Map<String, Object> map = JSONUtil.parseObj(extAttrsJson);
            return map == null ? null : map.get(key);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 按 ext_attrs 数值/标记排序（稳定排序，缺失按 0）。
     *
     * @param hits          命中列表（不修改入参）
     * @param extAttrsReader itemId → ext_attrs JSON 的读取器
     * @param extractor      JSON → 排序值
     * @param ascending      true=小在前；false=大在前
     */
    public static List<SearchHitVO> sortByExtAttr(List<SearchHitVO> hits,
                                                  Function<Long, String> extAttrsReader,
                                                  Function<String, Double> extractor,
                                                  boolean ascending) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        Map<Long, String> cache = new HashMap<>();
        Comparator<SearchHitVO> cmp = Comparator.comparingDouble(h -> {
            Long itemId = parseItemId(h.getItemId());
            if (itemId == null) {
                return 0.0;
            }
            String json = cache.computeIfAbsent(itemId, extAttrsReader);
            Double value = extractor.apply(json);
            return value == null ? 0.0 : value;
        });
        if (!ascending) {
            cmp = cmp.reversed();
        }
        List<SearchHitVO> sorted = new ArrayList<>(hits);
        sorted.sort(cmp);
        return sorted;
    }

    private static Long parseItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(itemId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}