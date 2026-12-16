package com.airag.infrastructure.observability;

import java.lang.reflect.Field;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G5 采样开关测试：ParentBased 语义 + 比例采样，只影响 span 的 sampled 标记，
 * 不改变 spanId 分配与父子链结构。
 */
class AgentObservabilitySamplingTest {

    private AgentObservability obs;

    @BeforeEach
    void enable() throws Exception {
        obs = new AgentObservability();
        Field enabled = AgentObservability.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(obs, true);
    }

    private void setRate(double rate) throws Exception {
        Field f = AgentObservability.class.getDeclaredField("sampleRate");
        f.setAccessible(true);
        f.setDouble(obs, rate);
    }

    @Test
    void fullSamplingKeepsAllSpansSampled() throws Exception {
        setRate(1.0D);
        assertTrue(obs.start("root", "INTERNAL", "req-1").isSampled());
        assertTrue(obs.startWithParent("tool", "INTERNAL", "req-1", "p").isSampled());
    }

    @Test
    void zeroSamplingDropsAllSpans() throws Exception {
        setRate(0.0D);
        GenAiSpan root = obs.start("root", "INTERNAL", "req-2");
        assertFalse(root.isSampled(), "采样率 0 时 root span 不导出");
        assertTrue(root.isEnabled(), "未采样 span 仍然 enabled（业务链路不受影响）");
        assertFalse(obs.startWithParent("tool", "INTERNAL", "req-2", "p").isSampled());
    }

    @Test
    void childInheritsParentSamplingDecision() throws Exception {
        // 父 span 未采样 → 子 span 继承（不采样）
        setRate(0.0D);
        GenAiSpan parent = obs.start("parent", "INTERNAL", "req-3");
        assertFalse(parent.isSampled());
        GenAiSpan child = obs.start("child", "INTERNAL", "req-3");
        assertFalse(child.isSampled(), "子 span 必须继承父 span 的未采样决策");
        assertEqualsParent(parent, child);
        obs.finish(child);
        obs.finish(parent); // 出栈，避免污染下一场景

        // 父 span 采样（rate=1）→ 子 span 继承采样
        setRate(1.0D);
        GenAiSpan parent2 = obs.start("parent2", "INTERNAL", "req-4");
        assertTrue(parent2.isSampled());
        GenAiSpan child2 = obs.start("child2", "INTERNAL", "req-4");
        assertTrue(child2.isSampled());
        assertEqualsParent(parent2, child2);
    }

    private void assertEqualsParent(GenAiSpan parent, GenAiSpan child) {
        org.junit.jupiter.api.Assertions.assertEquals(parent.getSpanId(), child.getParentSpanId());
        org.junit.jupiter.api.Assertions.assertEquals(parent.getTraceId(), child.getTraceId());
    }

    @Test
    void partialSamplingIsProbabilisticButBounded() throws Exception {
        setRate(0.5D);
        int sampled = 0;
        for (int i = 0; i < 200; i++) {
            GenAiSpan s = obs.start("root", "INTERNAL", "req-" + i);
            if (s.isSampled()) {
                sampled++;
            }
            obs.finish(s);
        }
        // 200 次 0.5 采样，正常应落在 60..140 区间；极窄概率下放宽到 30..170
        assertTrue(sampled > 30 && sampled < 170, "采样结果应大致符合 0.5 比例，实际=" + sampled);
    }
}
