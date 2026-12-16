package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 答案级可信度评分（P0-2 补齐）。
 *
 * <p>补的是核查发现的缺口：检索侧有 groundingStatus / initialConfidence 衰减，
 * 但答案生成侧没有 0-1 的"这个答案有多大把握"分数。本组件在答案生成后，
 * 纯粹基于本次授权检索证据计算一个启发式可信度分数，随响应返回给前端展示。</p>
 *
 * <p><b>重要语义</b>：本分数是"证据支撑度"的启发式估计（相关性 + 证据充分度），
 * <b>不等于事实验证</b>——高分只表示"答案有较强检索证据支撑"，不表示答案内容已做事实核查。
 * 前端展示时必须附此说明。</p>
 *
 * <p>三个维度（均可配权重，内部归一化）：
 * <ul>
 *   <li>relevance — top-1 命中分数（已归一化 [0,1]，含 rerank/新鲜度加权）；</li>
 *   <li>consistency — top-N 命中平均分，反映证据整体质量而非单条峰值；</li>
 *   <li>coverage — 证据条数充分度（min(n/expected, 1)），避免单条高分但孤立证据虚高。</li>
 * </ul>
 *
 * <p>默认关闭（{@code rag.answer.confidence-enabled=false}），不改变既有响应；
 * 开启后分数写入 {@code AskResponse.answerConfidence}，异常一律 fail-open（返回 null，不影响答案）。</p>
 */
@Component
public class AnswerConfidenceScorer {

    private static final Logger LOGGER = LoggerFactory.getLogger(AnswerConfidenceScorer.class);

    @Value("${rag.answer.confidence-enabled:false}")
    private boolean enabled = false;

    @Value("${rag.answer.confidence.top-score-weight:0.5}")
    private double topScoreWeight = 0.5d;

    @Value("${rag.answer.confidence.avg-score-weight:0.3}")
    private double avgScoreWeight = 0.3d;

    @Value("${rag.answer.confidence.coverage-weight:0.2}")
    private double coverageWeight = 0.2d;

    /** 达到该条数即认为证据充分（覆盖率满分）。 */
    @Value("${rag.answer.confidence.expected-hits:3}")
    private int expectedHits = 3;

    /** 结果：分数（0-1）+ 等级（high/medium/low）。 */
    public record Confidence(double score, String level) {}

    public boolean isEnabled() { return enabled; }

    /**
     * 基于答案与检索证据计算可信度。
     *
     * @param answer      生成的答案（空答案恒为 0/low）
     * @param contextHits 去重后的上下文命中（有序）
     * @return 分数与等级；关闭时返回 null 表示"未启用，不输出该字段"
     */
    public Confidence score(String answer, List<SearchHitVO> contextHits) {
        if (!enabled) {
            return null;
        }
        if (answer == null || answer.isBlank() || contextHits == null || contextHits.isEmpty()) {
            return new Confidence(0d, "low");
        }
        try {
            int n = contextHits.size();
            double topScore = safeScore(contextHits.get(0));
            double sum = 0d;
            for (SearchHitVO hit : contextHits) {
                sum += safeScore(hit);
            }
            double avgScore = sum / n;
            // 证据充分度：命中数达到 expected 即满分，避免堆砌弱证据刷分
            double sufficiency = Math.min(1d, Math.max(0d, (double) n / Math.max(1, expectedHits)));
            double totalWeight = Math.max(1e-9, topScoreWeight + avgScoreWeight + coverageWeight);
            double raw = (topScoreWeight * topScore + avgScoreWeight * avgScore + coverageWeight * sufficiency)
                    / totalWeight;
            double normalized = Math.round(Math.max(0d, Math.min(1d, raw)) * 1000d) / 1000d;
            return new Confidence(normalized, levelOf(normalized));
        } catch (RuntimeException e) {
            // 评分自身故障绝不阻断问答：降级为 null（不输出分数）
            LOGGER.warn("【可信度评分】计算失败，降级不输出 | reason={}", e.getMessage());
            return null;
        }
    }

    /** 分级文案阈值；仅描述证据支撑度，不做事实用语。 */
    public static String levelOf(double score) {
        if (score >= 0.75d) return "high";
        if (score >= 0.45d) return "medium";
        return "low";
    }

    private static double safeScore(SearchHitVO hit) {
        if (hit == null || hit.getScore() == null) return 0d;
        double s = hit.getScore();
        if (!Double.isFinite(s)) return 0d;
        return Math.max(0d, Math.min(1d, s));
    }
}
