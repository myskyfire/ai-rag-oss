package com.airag.domain.search.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * E1/E3：内容负责人（owner）与权威度（authority）排序加权工具。
 *
 * <p>owner/authority 作为 ext_attrs 标准键存储（过滤/展示链路天然支持，见
 * {@link MetadataFieldRegistry#extAttrStandardKeys()}）。本工具负责把 authority
 * 数值（约定 [0,1]，越大越权威）读出来并参与结果排序。权威度缺失按 0 处理，
 * 不影响既有相关性得分排序（score 仍是二级排序）。</p>
 */
@Component
public class AuthorityWeighting {

    public static final String KEY_OWNER = "owner";
    public static final String KEY_AUTHORITY = "authority";

    /** 从 ext_attrs JSON 读取 authority；解析失败或越界返回 null。 */
    public Double readAuthority(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> map = JSONUtil.parseObj(extAttrsJson);
            Object v = map == null ? null : map.get(KEY_AUTHORITY);
            double d;
            if (v instanceof Number n) {
                d = n.doubleValue();
            } else if (v instanceof String s && !s.isBlank()) {
                d = Double.parseDouble(s.trim());
            } else {
                return null;
            }
            if (Double.isNaN(d) || d < 0 || d > 1) {
                return null;
            }
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 按权威度排序（稳定排序，缺失按 0）。
     *
     * @param hits             命中列表（原地不改，返回新列表）
     * @param authorityReader  itemId → ext_attrs JSON 的读取器（可注入缓存）
     * @param ascending        true=权威度低在前；false=高在前
     */
    public List<SearchHitVO> sortByAuthority(List<SearchHitVO> hits,
                                             Function<Long, String> authorityReader,
                                             boolean ascending) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        Map<Long, Double> cache = new HashMap<>();
        Comparator<SearchHitVO> cmp = Comparator.comparingDouble(h -> {
            Long itemId = parseItemId(h.getItemId());
            if (itemId == null) {
                return 0.0;
            }
            return cache.computeIfAbsent(itemId, id -> {
                Double a = readAuthority(authorityReader.apply(id));
                return a == null ? 0.0 : a;
            });
        });
        if (!ascending) {
            cmp = cmp.reversed();
        }
        List<SearchHitVO> sorted = new java.util.ArrayList<>(hits);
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
