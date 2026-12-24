package com.airag.domain.search.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 查询期知识维护信号采集器（确定性、轻量、只读）。
 *
 * <p>采集两类信号：
 * <ol>
 *   <li><b>新鲜度</b>：直接使用 {@code applyFreshnessDecay} 已算出的
 *       {@code staleness=STALE / AGING}，零额外计算；</li>
 *   <li><b>冲突线索</b>：受控关系（{@code ext_attrs.conflictsWith / supersedes}）
 *       + 同关键词同单位不同数值的断言冲突。只产出线索，不做 LLM 语义裁决——
 *       完整冲突判定归蓝图阶段 7 的链路外作业。</li>
 * </ol>
 *
 * <p>输出仅含标题与断言摘要，不含 chunk 正文；并有信号条数上限防止刷屏。</p>
 */
public class MaintenanceSignalCollector {

    private static final Pattern ASSERTION = Pattern.compile(
            "([\\u4e00-\\u9fa5A-Za-z]{2,12}?)\\s*(?:[:：为是])?\\s*(\\d+(?:\\.\\d+)?)\\s*"
                    + "(天|小时|分钟|秒|年|月|%|元|次|人|GB|MB|KB|万|亿)");

    private static final SourceAuthorityArbiter AUTHORITY = new SourceAuthorityArbiter();

    /** 采集参数。 */
    public record Options(boolean onAging, double maxAuthorityGap, int maxSignals) {
        public static Options defaults() {
            return new Options(true, 0.15D, 10);
        }
    }

    public List<KnowledgeMaintenanceSignal> collect(List<SearchHitVO> hits,
                                                    Map<Long, KnowledgeItemEntity> entities,
                                                    Options opts) {
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        Options o = opts == null ? Options.defaults() : opts;
        Map<Long, KnowledgeItemEntity> entityMap = entities == null ? Map.of() : entities;
        List<KnowledgeMaintenanceSignal> signals = new ArrayList<>();
        Set<String> seenConflictKeys = new HashSet<>();

        // 1. 新鲜度信号（AGING / STALE）
        for (SearchHitVO hit : hits) {
            String staleness = hit.getStaleness();
            if (!"STALE".equals(staleness) && !(o.onAging() && "AGING".equals(staleness))) {
                continue;
            }
            Long itemId = parseItemId(hit.getItemId());
            if (itemId == null) {
                continue;
            }
            String issueType = "STALE".equals(staleness)
                    ? KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE
                    : KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_AGING;
            signals.add(new KnowledgeMaintenanceSignal(
                    issueType, itemId, null, parseKbId(hit.getKbId()),
                    hit.getStalenessWarning() == null ? "知识新鲜度已低于建议阈值" : hit.getStalenessWarning(),
                    shortTitle(hit)));
            if (signals.size() >= o.maxSignals()) {
                return signals;
            }
        }

        // 2. 受控关系冲突：ext_attrs 声明了 conflictsWith / supersedes 且双方都在本轮命中集合中
        Set<Long> hitItemIds = new LinkedHashSet<>();
        for (SearchHitVO hit : hits) {
            Long id = parseItemId(hit.getItemId());
            if (id != null) {
                hitItemIds.add(id);
            }
        }
        for (SearchHitVO hit : hits) {
            Long itemId = parseItemId(hit.getItemId());
            KnowledgeItemEntity entity = itemId == null ? null : entityMap.get(itemId);
            if (entity == null) {
                continue;
            }
            Set<String> related = parseRelatedIds(entity.getExtAttrs());
            for (String raw : related) {
                Long other = parseItemId(raw);
                if (other == null || Objects.equals(other, itemId) || !hitItemIds.contains(other)) {
                    continue;
                }
                long low = Math.min(itemId, other);
                long high = Math.max(itemId, other);
                String key = "declared:" + low + ":" + high;
                if (!seenConflictKeys.add(key)) {
                    continue;
                }
                signals.add(new KnowledgeMaintenanceSignal(
                        KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_CONFLICT,
                        low, high, parseKbId(hit.getKbId()),
                        "命中文档存在显式声明的冲突或版本替代关系，请核对",
                        shortTitle(hit) + " ↔ " + low + "/" + high));
                if (signals.size() >= o.maxSignals()) {
                    return signals;
                }
            }
        }

        // 3. 数值断言冲突：同一关键词 + 单位但数值不同，且双方权威度接近（同级）
        Map<Long, Double> authorityByItem = new LinkedHashMap<>();
        Map<Long, SearchHitVO> firstHitByItem = new LinkedHashMap<>();
        Map<Long, List<Assertion>> assertionsByItem = new LinkedHashMap<>();
        for (SearchHitVO hit : hits) {
            Long itemId = parseItemId(hit.getItemId());
            if (itemId == null || firstHitByItem.containsKey(itemId)) {
                continue;
            }
            firstHitByItem.put(itemId, hit);
            String extAttrs = itemId == null ? null : entityMap.get(itemId) == null
                    ? null : entityMap.get(itemId).getExtAttrs();
            Double authority = AUTHORITY.readAuthority(extAttrs);
            authorityByItem.put(itemId, authority == null ? 0.0D : authority);
            List<Assertion> assertions = extractAssertions(hit.getTitle(), hit.getSnippet());
            if (!assertions.isEmpty()) {
                assertionsByItem.put(itemId, assertions);
            }
        }
        List<Long> itemIds = new ArrayList<>(assertionsByItem.keySet());
        for (int i = 0; i < itemIds.size(); i++) {
            long left = itemIds.get(i);
            for (int j = i + 1; j < itemIds.size(); j++) {
                long right = itemIds.get(j);
                if (Math.abs(authorityByItem.get(left) - authorityByItem.get(right)) > o.maxAuthorityGap()) {
                    continue;
                }
                for (Assertion a : assertionsByItem.get(left)) {
                    for (Assertion b : assertionsByItem.get(right)) {
                        if (!a.keyword().equals(b.keyword()) || !a.unit().equals(b.unit())
                                || a.value().equals(b.value())) {
                            continue;
                        }
                        String key = "assertion:" + left + ":" + right + ":" + a.keyword() + ":" + a.unit();
                        if (!seenConflictKeys.add(key)) {
                            continue;
                        }
                        SearchHitVO representative = firstHitByItem.get(left);
                        signals.add(new KnowledgeMaintenanceSignal(
                                KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_CONFLICT,
                                left, right, parseKbId(representative.getKbId()),
                                "命中内容对同一指标给出不同数值，请核对",
                                a.keyword() + ": " + a.value() + a.unit() + " vs "
                                        + b.value() + b.unit()));
                        if (signals.size() >= o.maxSignals()) {
                            return signals;
                        }
                    }
                }
            }
        }
        return signals;
    }

    private record Assertion(String keyword, String value, String unit) {
    }

    private static List<Assertion> extractAssertions(String title, String snippet) {
        String text = ((title == null ? "" : title) + " " + (snippet == null ? "" : snippet)).trim();
        if (text.isEmpty()) {
            return List.of();
        }
        List<Assertion> result = new ArrayList<>();
        Matcher matcher = ASSERTION.matcher(text);
        while (matcher.find() && result.size() < 3) {
            result.add(new Assertion(matcher.group(1), matcher.group(2), matcher.group(3)));
        }
        return result;
    }

    private static Set<String> parseRelatedIds(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        try {
            Map<String, Object> map = JSONUtil.parseObj(extAttrsJson);
            if (map == null) {
                return result;
            }
            for (String key : List.of("conflictsWith", "supersedes")) {
                Object v = map.get(key);
                if (v instanceof JSONArray arr) {
                    for (Object item : arr) {
                        addIfPresent(result, item);
                    }
                } else if (v instanceof List<?> list) {
                    for (Object item : list) {
                        addIfPresent(result, item);
                    }
                } else if (v != null) {
                    for (String part : String.valueOf(v).split("[,;\\s]+")) {
                        addIfPresent(result, part);
                    }
                }
            }
        } catch (Exception e) {
            return Set.of();
        }
        return result;
    }

    private static void addIfPresent(Set<String> result, Object value) {
        if (value == null) {
            return;
        }
        String s = String.valueOf(value).trim();
        if (!s.isEmpty()) {
            result.add(s);
        }
    }

    private static String shortTitle(SearchHitVO hit) {
        String title = hit.getTitle() != null ? hit.getTitle() : hit.getItemTitle();
        if (title == null || title.isBlank()) {
            return "item=" + hit.getItemId();
        }
        return title.length() <= 60 ? title : title.substring(0, 60) + "...";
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

    private static Long parseKbId(String kbId) {
        if (kbId == null || kbId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(kbId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
