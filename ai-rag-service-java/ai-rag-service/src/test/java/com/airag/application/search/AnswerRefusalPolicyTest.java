package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnswerRefusalPolicyTest {

    private final AnswerRefusalPolicy policy = new AnswerRefusalPolicy();

    private SearchHitVO hit(double score) {
        SearchHitVO h = new SearchHitVO();
        h.setScore(score);
        return h;
    }

    @Test
    @DisplayName("默认关闭时不拒答")
    void disabledByDefault() {
        ReflectionTestUtils.setField(policy, "enabled", false);
        assertFalse(policy.decide(Collections.emptyList()).refuse());
        assertFalse(policy.decide(List.of(hit(0.01))).refuse());
    }

    @Test
    @DisplayName("开启后：top-1 分数低于阈值触发拒答")
    void refuseWhenLowScore() {
        ReflectionTestUtils.setField(policy, "enabled", true);
        ReflectionTestUtils.setField(policy, "threshold", 0.3d);
        AnswerRefusalPolicy.Decision d = policy.decide(List.of(hit(0.25), hit(0.1)));
        assertTrue(d.refuse());
        assertEquals(0.25, d.topScore());
        assertNotNull(d.message());
    }

    @Test
    @DisplayName("开启后：分数达标或通过时不拒答")
    void passWhenScoreOkOrNoHitsPolicy() {
        ReflectionTestUtils.setField(policy, "enabled", true);
        ReflectionTestUtils.setField(policy, "threshold", 0.3d);
        assertFalse(policy.decide(List.of(hit(0.5))).refuse());
        assertFalse(policy.decide(List.of(hit(0.3))).refuse(), "等于阈值应放行");
    }

    @Test
    @DisplayName("开启后：无检索证据触发拒答")
    void refuseWhenNoEvidence() {
        ReflectionTestUtils.setField(policy, "enabled", true);
        ReflectionTestUtils.setField(policy, "threshold", 0.3d);
        assertTrue(policy.decide(null).refuse());
        assertTrue(policy.decide(Collections.emptyList()).refuse());
    }
}
