package com.airag.application.faq;

import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.repository.FaqRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * FAQ 优先匹配服务。
 *
 * <p>业界做法（WeKnora 等）：FAQ 是「口径层」，命中即直接给标准答案，优先于文档检索。
 * 反例问（negative_questions）作为负例过滤：查询命中某条的反例问则剔除该条，
 * 典型场景「不支持 X 吗」避免命中「支持 X」。反例不写入正文索引，只在匹配后处理。</p>
 *
 * <p>匹配策略（保守、可预期）：归一化后做精确/包含匹配，标准问权重高于相似问；
 * 不引入 embedding，避免与文档检索重复计费。只处理 active + published（兼容存量 approved）+ 有效期内的条目。</p>
 */
@Service
public class FaqMatchService {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqMatchService.class);

    /** FAQ 命中被视为「高置信度、可直接回答」的最低分（精确匹配=10，相似问=6）。 */
    public static final double DIRECT_ANSWER_THRESHOLD = 9.0;

    private final FaqRepository faqRepository;

    public FaqMatchService(FaqRepository faqRepository) {
        this.faqRepository = faqRepository;
    }

    /** 单条 FAQ 匹配结果。 */
    public record FaqMatch(FaqEntity faq, double score, String matchedQuestion) {}

    /**
     * 在给定知识库范围内匹配 FAQ。返回按分数降序的命中列表（已做反例过滤）。
     */
    public List<FaqMatch> match(String query, Collection<Long> kbIds) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = normalize(query);
        List<FaqEntity> candidates;
        try {
            candidates = faqRepository.listRetrievable(kbIds);
        } catch (RuntimeException e) {
            LOGGER.warn("【FAQ匹配】加载可检索FAQ失败，跳过FAQ增强 | reason={}", e.getMessage());
            return List.of();
        }
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }

        List<FaqMatch> matches = new ArrayList<>();
        for (FaqEntity faq : candidates) {
            // 1. 反例过滤：命中任一反例问 → 剔除该条（优先级最高）
            if (hitsAny(normalizeList(faq.getNegativeQuestions()), q)) {
                LOGGER.debug("【FAQ匹配】反例命中剔除 | faqId={} | query={}", faq.getId(), query);
                continue;
            }
            // 2. 标准问精确/包含
            String standard = normalize(faq.getQuestion());
            if (standard.equals(q)) {
                matches.add(new FaqMatch(faq, 10.0, faq.getQuestion()));
                continue;
            }
            if (!standard.isEmpty() && (q.contains(standard) || standard.contains(q))) {
                matches.add(new FaqMatch(faq, 7.0, faq.getQuestion()));
                continue;
            }
            // 3. 相似问（question_alias）
            List<String> aliases = normalizeList(faq.getQuestionAlias());
            for (String alias : aliases) {
                if (alias.equals(q)) {
                    matches.add(new FaqMatch(faq, 6.0, alias));
                    break;
                }
                if (!alias.isEmpty() && (q.contains(alias) || alias.contains(q))) {
                    matches.add(new FaqMatch(faq, 5.0, alias));
                    break;
                }
            }
        }
        matches.sort(Comparator.comparingDouble(FaqMatch::score).reversed());
        return matches;
    }

    /**
     * 把 FAQ 命中转成可用于 LLM context 的 SearchHitVO（FAQ 答案作为 snippet）。
     * 这样 ASK 的 context 拼装/引用逻辑无需为 FAQ 特判。
     */
    public SearchHitVO toHit(FaqMatch match) {
        FaqEntity faq = match.faq();
        SearchHitVO hit = new SearchHitVO();
        hit.setItemId(faq.getItemId() != null ? String.valueOf(faq.getItemId()) : "faq-" + faq.getId());
        hit.setKbId(faq.getKbId() != null ? String.valueOf(faq.getKbId()) : null);
        hit.setChunkId("faq-" + faq.getId());
        hit.setTitle("FAQ：" + faq.getQuestion());
        hit.setItemTitle(faq.getQuestion());
        hit.setSnippet(faq.getAnswer());
        hit.setScore(match.score());
        hit.setChunkType("faq");
        hit.setSourceType("faq");
        hit.setSourceUrl(faq.getSourceUrl());
        hit.setSourceRef(faq.getSourceDocKey());
        return hit;
    }

    /** 是否存在高置信度、可直接回答的 FAQ 命中（使用默认阈值 9.0）。 */
    public FaqMatch directMatch(String query, Collection<Long> kbIds) {
        return directMatch(query, kbIds, DIRECT_ANSWER_THRESHOLD);
    }

    /**
     * 是否存在达到指定阈值的 FAQ 命中，可用于直接回答（跳过 LLM）。
     *
     * @param threshold 最低分（标准问精确=10、包含=7、相似问精确=6、相似问包含=5），
     *                  由知识库配置 faqPriorityThreshold 提供，调用方保证已钳制到 [6,10]。
     */
    public FaqMatch directMatch(String query, Collection<Long> kbIds, double threshold) {
        List<FaqMatch> matches = match(query, kbIds);
        if (matches.isEmpty()) {
            return null;
        }
        return matches.get(0).score() >= threshold ? matches.get(0) : null;
    }

    private static boolean hitsAny(List<String> candidates, String normalizedQuery) {
        for (String c : candidates) {
            if (!c.isEmpty() && normalizedQuery.contains(c)) {
                return true;
            }
        }
        return false;
    }

    /** 兼容 JSON 数组文本（["a","b"]）与分号分隔（a;b）两种格式。 */
    private static List<String> normalizeList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            try {
                for (Object o : JSONUtil.parseArray(trimmed)) {
                    if (o != null) {
                        out.add(normalize(o.toString()));
                    }
                }
                return out;
            } catch (RuntimeException ignored) {
                // fallthrough to semicolon split
            }
        }
        for (String part : trimmed.split(";")) {
            if (!part.isBlank()) {
                out.add(normalize(part));
            }
        }
        return out;
    }

    /** 归一化：小写、去空白与常见标点，繁简/全半角不在此处理（依赖下游分词）。 */
    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}\\uFF0C\\uFF0E\\uFF1F\\uFF01\\u3002\\uFF1A\\uFF1B]", "")
                .trim();
    }
}
