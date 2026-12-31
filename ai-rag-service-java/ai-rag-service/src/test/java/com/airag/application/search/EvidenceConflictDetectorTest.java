package com.airag.application.search;

import com.airag.domain.search.vo.EvidenceConflictVO;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EvidenceConflictDetectorTest {

    private EvidenceConflictDetector detector(boolean promptEnabled, boolean detectEnabled) {
        EvidenceConflictDetector d = new EvidenceConflictDetector();
        ReflectionTestUtils.setField(d, "promptEnabled", promptEnabled);
        ReflectionTestUtils.setField(d, "detectEnabled", detectEnabled);
        return d;
    }

    @Test
    void promptInstructionDefaultContainsConflictRuleAndMarkerStyle() {
        EvidenceConflictDetector d = detector(true, false);
        String withCitations = d.promptInstruction(true);
        assertTrue(withCitations.contains("conflicting"));
        assertTrue(withCitations.contains("[S#]"));
        assertTrue(d.promptInstruction(false).contains("[#]"));
        assertTrue(d.isActive());
        assertFalse(d.isDetectEnabled());
    }

    @Test
    void promptInstructionEmptyWhenDisabled() {
        EvidenceConflictDetector d = detector(false, false);
        assertEquals("", d.promptInstruction(true));
        assertFalse(d.isActive());
    }

    @Test
    void parseConflictsValidatesMarkersAndDeduplicates() {
        EvidenceConflictDetector d = detector(true, true);
        String raw = "```json\n{\"conflicts\":["
                + "{\"markers\":[\"S1\",\"S3\"],\"reason\":\"超时配置 30s 与 60s 不一致\"},"
                + "{\"markers\":[\"S1\",\"S3\"],\"reason\":\"重复\"},"
                + "{\"markers\":[\"S1\",\"S9\"],\"reason\":\"越界标记\"},"
                + "{\"markers\":[\"S2\",\"S2\"],\"reason\":\"自冲突\"}"
                + "]}\n```";
        List<EvidenceConflictVO> conflicts = d.parseConflicts(raw, 4, true);
        assertEquals(1, conflicts.size());
        assertEquals(List.of("[S1]", "[S3]"), conflicts.get(0).getMarkers());
        assertEquals(EvidenceConflictVO.SOURCE_LLM_REVIEW, conflicts.get(0).getSource());
        assertTrue(conflicts.get(0).getReason().contains("30s"));
    }

    @Test
    void parseConflictsFailOpenOnGarbageOrEmpty() {
        EvidenceConflictDetector d = detector(true, true);
        assertTrue(d.parseConflicts("no json here", 4, true).isEmpty());
        assertTrue(d.parseConflicts("{\"conflicts\":[]}", 4, true).isEmpty());
        assertTrue(d.parseConflicts(null, 4, true).isEmpty());
        assertTrue(d.parseConflicts("{\"conflicts\":[{\"markers\":[\"S1\",\"S2\"]}]}", 1, true).isEmpty());
    }

    @Test
    void annotateDetectsExplicitConflictDeclarationAndMarkers() {
        EvidenceConflictDetector d = detector(true, false);
        String answer = "两份文档对超时时间说法不一：[S1] 写的是 30 秒，[S3] 写的是 60 秒，存在冲突。";
        List<EvidenceConflictVO> conflicts = d.annotate(answer, List.of());
        assertEquals(1, conflicts.size());
        assertEquals(EvidenceConflictVO.SOURCE_ANSWER_DECLARED, conflicts.get(0).getSource());
        assertEquals(List.of("[S1]", "[S3]"), conflicts.get(0).getMarkers());
    }

    @Test
    void annotateNormalAnswerProducesNoWarning() {
        EvidenceConflictDetector d = detector(true, false);
        assertTrue(d.annotate("根据 [S1]，超时为 30 秒。", List.of()).isEmpty());
        assertTrue(d.annotate("知识库中没有相关信息。", List.of()).isEmpty());
    }

    @Test
    void annotateDisabledGloballyReturnsEmpty() {
        EvidenceConflictDetector d = detector(false, false);
        assertTrue(d.annotate("两份文档存在冲突 [S1] [S2]", List.of()).isEmpty());
    }

    @Test
    void detectedConflictInstructionIncludesBothSides() {
        EvidenceConflictDetector d = detector(true, true);
        String hint = d.detectedConflictInstruction(
                List.of(new EvidenceConflictVO(List.of("[S1]", "[S2]"), "数值矛盾",
                        EvidenceConflictVO.SOURCE_LLM_REVIEW)));
        assertTrue(hint.contains("[S1]"));
        assertTrue(hint.contains("[S2]"));
        assertTrue(hint.contains("数值矛盾"));
    }
}
