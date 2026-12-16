package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnswerConfidenceScorerTest {

    private AnswerConfidenceScorer scorer;

    @BeforeEach
    void setUp() {
        scorer = new AnswerConfidenceScorer();
        ReflectionTestUtils.setField(scorer, "topScoreWeight", 0.5d);
        ReflectionTestUtils.setField(scorer, "avgScoreWeight", 0.3d);
        ReflectionTestUtils.setField(scorer, "coverageWeight", 0.2d);
        ReflectionTestUtils.setField(scorer, "expectedHits", 3);
    }

    private SearchHitVO hit(double score) {
        SearchHitVO h = new SearchHitVO();
        h.setScore(score);
        return h;
    }

    @Test
    @DisplayName("默认关闭时不输出分数")
    void disabledByDefault() {
        ReflectionTestUtils.setField(scorer, "enabled", false);
        assertNull(scorer.score("答案", List.of(hit(0.9))));
    }

    @Test
    @DisplayName("开启后：空答案或无证据为 low/0")
    void emptyAnswerOrNoEvidence() {
        ReflectionTestUtils.setField(scorer, "enabled", true);
        AnswerConfidenceScorer.Confidence c1 = scorer.score("", List.of(hit(0.9)));
        assertEquals(0d, c1.score());
        assertEquals("low", c1.level());
        AnswerConfidenceScorer.Confidence c2 = scorer.score("答案", Collections.emptyList());
        assertEquals(0d, c2.score());
        assertEquals("low", c2.level());
    }

    @Test
    @DisplayName("开启后：高分多证据得到 high")
    void highScoreManyHits() {
        ReflectionTestUtils.setField(scorer, "enabled", true);
        AnswerConfidenceScorer.Confidence c = scorer.score("答案", List.of(hit(0.95), hit(0.9), hit(0.88)));
        assertTrue(c.score() > 0.75d, "score=" + c.score());
        assertEquals("high", c.level());
    }

    @Test
    @DisplayName("开启后：单条高分但证据稀疏被充分度压低，不会满分")
    void sparseEvidenceNotFullScore() {
        ReflectionTestUtils.setField(scorer, "enabled", true);
        AnswerConfidenceScorer.Confidence c = scorer.score("答案", List.of(hit(0.95)));
        assertTrue(c.score() < 0.95d, "单条证据不应满分: " + c.score());
    }

    @Test
    @DisplayName("分数恒在 [0,1]，含异常 score 值")
    void boundedScore() {
        ReflectionTestUtils.setField(scorer, "enabled", true);
        AnswerConfidenceScorer.Confidence c = scorer.score("答案",
            List.of(hit(1.5), hit(-0.3), hit(Double.NaN)));
        assertTrue(c.score() >= 0d && c.score() <= 1d, "score=" + c.score());
    }

    @Test
    @DisplayName("等级阈值")
    void levelThresholds() {
        assertEquals("high", AnswerConfidenceScorer.levelOf(0.75d));
        assertEquals("medium", AnswerConfidenceScorer.levelOf(0.45d));
        assertEquals("low", AnswerConfidenceScorer.levelOf(0.44d));
    }
}
