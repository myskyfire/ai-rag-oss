package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 确定性拒答策略（V2.1 补齐）。
 *
 * <p>补的是 V2.0 核查发现的缺口：{@code refuseThreshold} 参数此前只在 preset 参数表里透传，
 * 检索/问答主链路无消费逻辑，只有 {@code buildAskPrompt()} 的 prompt 软引导（靠 LLM 自觉）。
 * 本组件在"检索完成、调 LLM 之前"按 top-1 命中分数做确定性判断——分数低于阈值直接拒答，
 * 不调用 LLM、不产生 token 成本。</p>
 *
 * <p>设计取舍：
 * <ul>
 *   <li>默认关闭（{@code rag.answer.refuse-enabled=false}），不改变既有答案行为；</li>
 *   <li>阈值取 top-1 hit 的 score（已归一化到 [0,1]，含 rerank/新鲜度加权）；</li>
 *   <li>FAQ 直接回答不经过本策略（FAQ 有独立的 KB 阈值判定，先于 LLM 执行）；</li>
 *   <li>only search（needSearchOnly）不拒答——用户只要检索结果，没有"回答"环节。</li>
 * </ul>
 */
@Component
public class AnswerRefusalPolicy {

    private static final Logger LOGGER = LoggerFactory.getLogger(AnswerRefusalPolicy.class);

    /** 总开关：默认关闭，避免改变既有行为。 */
    @Value("${rag.answer.refuse-enabled:false}")
    private boolean enabled = false;

    /** 拒答阈值 [0,1]，低于此分数视为证据不足。 */
    @Value("${rag.answer.refuse-threshold:0.3}")
    private double threshold = 0.3d;

    public record Decision(boolean refuse, String message, double topScore) {}

    /**
     * 基于检索结果判断是否拒答。
     *
     * @param hits 已完成 ACL 过滤、去重后的候选命中（有序，top-1 在首位）
     * @return 决策；PASS 时 refuse=false
     */
    public Decision decide(List<SearchHitVO> hits) {
        if (!enabled) {
            return new Decision(false, null, 0d);
        }
        if (hits == null || hits.isEmpty()) {
            LOGGER.info("【拒答】无检索证据，触发拒答 | threshold={}", threshold);
            return new Decision(true, refusalMessage(), 0d);
        }
        double topScore = hits.get(0).getScore() == null ? 0d : hits.get(0).getScore();
        if (topScore < threshold) {
            LOGGER.info("【拒答】top-1 分数低于阈值，触发拒答 | topScore={} | threshold={}", topScore, threshold);
            return new Decision(true, refusalMessage(), topScore);
        }
        return new Decision(false, null, topScore);
    }

    private String refusalMessage() {
        return "根据现有知识库内容，暂时无法回答这个问题。建议您换个表述，或联系知识库管理员补充相关资料。";
    }

    public boolean isEnabled() { return enabled; }
    public double getThreshold() { return threshold; }
}
