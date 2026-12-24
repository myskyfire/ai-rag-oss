package com.airag.domain.search.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 权威源分层裁决器：同源副本去重 + 近分权威破局 + 每源配额。
 *
 * <p>定位：权威度来自受控元数据 {@code ext_attrs.authority}（[0,1]，越大越权威），
 * 只作为<strong>资格相当时的破局者</strong>，不压倒语义相关性——语义分差超过
 * {@link Options#tieDelta()} 时绝不干预排序。</p>
 *
 * <p>与已有 {@link AuthorityWeighting} 的关系：后者负责显式 {@code sortBy=authority} 排序，
 * 本类负责检索主链路中的克制裁决，两者共用同一份权威度字段与读取口径。</p>
 *
 * <p>裁决结果只写 {@link SearchHitVO#getMetadata()} 的只读留痕字段，不修改 score，
 * 不改变调用方既有响应结构；整条链路为纯内存计算，无外部 IO。</p>
 */
public class SourceAuthorityArbiter {

    private static final AuthorityWeighting WEIGHTING = new AuthorityWeighting();

    public static final String META_AUTHORITY = "authority";
    public static final String META_DECISION = "authorityDecision";
    public static final String DECISION_PROMOTED = "promoted_by_authority";
    public static final String DECISION_DEDUPED = "deduped_source_ref";

    /** 裁决参数。 */
    public record Options(double tieDelta, double minAuthorityGap, int maxPerSource, int maxRounds) {
        public static Options defaults() {
            return new Options(0.05D, 0.20D, 0, 3);
        }
    }

    /**
     * 执行裁决。
     *
     * @param hits      候选命中（原地不改，返回新列表）
     * @param entityMap itemId → 知识对象（用于读取 ext_attrs；可为空）
     * @param options   裁决参数
     */
    public List<SearchHitVO> arbitrate(List<SearchHitVO> hits,
                                       Map<Long, KnowledgeItemEntity> entityMap,
                                       Options options) {
        if (hits == null || hits.isEmpty()) {
            return hits == null ? Collections.emptyList() : hits;
        }
        Options opts = options == null ? Options.defaults() : options;
        Map<Long, KnowledgeItemEntity> entities = entityMap == null ? Collections.emptyMap() : entityMap;

        // 1. 同源副本去重：不同 itemId 但相同 sourceType+sourceRef 视为重复入库，
        //    保留权威度最高者（同分保留得分最高者）；同一 itemId 的多个 chunk 不受影响。
        List<SearchHitVO> current = dedupeSourceRef(hits, entities, opts);

        // 2. 近分权威破局：仅相邻、语义分差在 tieDelta 内且权威度差达到门槛时上浮，
        //    有限轮次避免破坏整体相关性排序。
        current = promoteByAuthority(current, entities, opts);

        // 3. 每源配额（可选，0=不限）：防止单一来源刷屏。
        current = applyPerSourceQuota(current, opts.maxPerSource());

        // 4. 裁决留痕：把权威度写入 metadata，不修改 score。
        annotateAuthority(current, entities);
        return current;
    }

    /** 从 ext_attrs 读取权威度；缺失或越界返回 null。 */
    public Double readAuthority(String extAttrsJson) {
        return WEIGHTING.readAuthority(extAttrsJson);
    }

    /** 从 ext_attrs 读取内容负责人标识（可为 userId 字符串或外部账号名）。 */
    public static String readOwner(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> map = JSONUtil.parseObj(extAttrsJson);
            Object v = map == null ? null : map.get(AuthorityWeighting.KEY_OWNER);
            if (v == null) {
                return null;
            }
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? null : s;
        } catch (Exception e) {
            return null;
        }
    }

    private List<SearchHitVO> dedupeSourceRef(List<SearchHitVO> hits,
                                              Map<Long, KnowledgeItemEntity> entities,
                                              Options opts) {
        Map<String, List<SearchHitVO>> groups = new LinkedHashMap<>();
        for (SearchHitVO hit : hits) {
            String key = sourceKey(hit);
            if (key != null) {
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(hit);
            }
        }
        Set<Long> droppedItemIds = new LinkedHashSet<>();
        Set<String> dedupedKeys = new LinkedHashSet<>();
        for (Map.Entry<String, List<SearchHitVO>> groupEntry : groups.entrySet()) {
            List<SearchHitVO> group = groupEntry.getValue();
            Map<Long, List<SearchHitVO>> byItem = new LinkedHashMap<>();
            for (SearchHitVO hit : group) {
                Long itemId = parseItemId(hit.getItemId());
                if (itemId != null) {
                    byItem.computeIfAbsent(itemId, k -> new ArrayList<>()).add(hit);
                }
            }
            if (byItem.size() <= 1) {
                continue;
            }
            Long bestItemId = null;
            double bestAuthority = -1.0D;
            double bestScore = -Double.MAX_VALUE;
            for (Map.Entry<Long, List<SearchHitVO>> e : byItem.entrySet()) {
                String extAttrs = extAttrsOf(e.getKey(), entities);
                Double authority = readAuthority(extAttrs);
                double a = authority == null ? 0.0D : authority;
                double maxScore = e.getValue().stream()
                        .mapToDouble(h -> h.getScore() == null ? 0.0D : h.getScore())
                        .max().orElse(0.0D);
                if (bestItemId == null || a > bestAuthority + 1e-9
                        || (Math.abs(a - bestAuthority) <= 1e-9 && maxScore > bestScore)) {
                    bestItemId = e.getKey();
                    bestAuthority = a;
                    bestScore = maxScore;
                }
            }
            for (Long itemId : byItem.keySet()) {
                if (!Objects.equals(itemId, bestItemId)) {
                    droppedItemIds.add(itemId);
                    dedupedKeys.add(groupEntry.getKey());
                }
            }
        }
        if (droppedItemIds.isEmpty()) {
            return hits;
        }
        List<SearchHitVO> kept = new ArrayList<>();
        for (SearchHitVO hit : hits) {
            Long itemId = parseItemId(hit.getItemId());
            if (itemId != null && droppedItemIds.contains(itemId)) {
                continue;
            }
            kept.add(hit);
        }
        // 在保留下来的首个命中上记录去重标记，便于运营核对
        for (SearchHitVO hit : kept) {
            if (sourceKey(hit) != null && dedupedKeys.contains(sourceKey(hit))) {
                appendMeta(hit, META_DECISION, DECISION_DEDUPED);
                break;
            }
        }
        return kept;
    }

    private List<SearchHitVO> promoteByAuthority(List<SearchHitVO> hits,
                                                 Map<Long, KnowledgeItemEntity> entities,
                                                 Options opts) {
        if (hits.size() < 2 || opts.tieDelta() < 0 || opts.minAuthorityGap() <= 0) {
            return hits;
        }
        List<SearchHitVO> current = new ArrayList<>(hits);
        double[] authority = new double[current.size()];
        for (int i = 0; i < current.size(); i++) {
            Double a = readAuthority(extAttrsOf(parseItemId(current.get(i).getItemId()), entities));
            authority[i] = a == null ? 0.0D : a;
        }
        int rounds = Math.max(1, opts.maxRounds());
        for (int round = 0; round < rounds; round++) {
            boolean swapped = false;
            for (int i = 1; i < current.size(); i++) {
                double gap = Math.abs(scoreOf(current.get(i)) - scoreOf(current.get(i - 1)));
                if (gap <= opts.tieDelta() && authority[i] - authority[i - 1] >= opts.minAuthorityGap()) {
                    Collections.swap(current, i - 1, i);
                    double tmp = authority[i];
                    authority[i] = authority[i - 1];
                    authority[i - 1] = tmp;
                    appendMeta(current.get(i - 1), META_DECISION, DECISION_PROMOTED);
                    swapped = true;
                }
            }
            if (!swapped) {
                break;
            }
        }
        return current;
    }

    private List<SearchHitVO> applyPerSourceQuota(List<SearchHitVO> hits, int maxPerSource) {
        if (maxPerSource <= 0 || hits.size() <= maxPerSource) {
            return hits;
        }
        Map<String, Integer> counts = new HashMap<>();
        List<SearchHitVO> kept = new ArrayList<>();
        for (SearchHitVO hit : hits) {
            String sourceType = hit.getSourceType() == null ? "unknown" : hit.getSourceType();
            int count = counts.getOrDefault(sourceType, 0);
            if (count < maxPerSource) {
                kept.add(hit);
                counts.put(sourceType, count + 1);
            }
        }
        return kept;
    }

    private void annotateAuthority(List<SearchHitVO> hits, Map<Long, KnowledgeItemEntity> entities) {
        for (SearchHitVO hit : hits) {
            Double a = readAuthority(extAttrsOf(parseItemId(hit.getItemId()), entities));
            if (a != null) {
                appendMeta(hit, META_AUTHORITY, a);
            }
        }
    }

    private static void appendMeta(SearchHitVO hit, String key, Object value) {
        Map<String, Object> existing = hit.getMetadata();
        Map<String, Object> mutable = existing == null ? new LinkedHashMap<>() : new LinkedHashMap<>(existing);
        Object prev = mutable.get(key);
        if (prev instanceof Set<?> set) {
            Set<Object> combined = new LinkedHashSet<>(set);
            combined.add(value);
            mutable.put(key, combined);
        } else if (prev instanceof List<?> list) {
            List<Object> combined = new ArrayList<>(list);
            combined.add(value);
            mutable.put(key, combined);
        } else {
            mutable.put(key, value);
        }
        hit.setMetadata(mutable);
    }

    private static String extAttrsOf(Long itemId, Map<Long, KnowledgeItemEntity> entities) {
        KnowledgeItemEntity entity = itemId == null ? null : entities.get(itemId);
        return entity == null ? null : entity.getExtAttrs();
    }

    private static Double scoreOf(SearchHitVO hit) {
        return hit.getScore() == null ? 0.0D : hit.getScore();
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

    private static String sourceKey(SearchHitVO hit) {
        if (hit.getSourceType() == null || hit.getSourceRef() == null || hit.getSourceRef().isBlank()) {
            return null;
        }
        return hit.getSourceType() + "|" + hit.getSourceRef().trim();
    }
}
