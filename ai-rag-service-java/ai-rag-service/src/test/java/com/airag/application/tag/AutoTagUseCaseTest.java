package com.airag.application.tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 自动打标解析逻辑单测（不依赖 LLM/DB）。 */
class AutoTagUseCaseTest {

    @Test
    void parsesPickedTagsWithThresholdAndCandidateWhitelist() {
        String raw = """
                ```json
                {"tags":[{"name":"升级","confidence":0.92},{"name":"运维","confidence":0.6},{"name":"不存在的标签","confidence":0.99}]}
                ```
                """;
        List<String> picked = AutoTagUseCase.parsePickedTags(raw, List.of("升级", "运维"), 0.75);
        assertEquals(List.of("升级"), picked);
    }

    @Test
    void keepsMultipleQualifiedTagsInCandidateOrder() {
        String raw = "{\"tags\":[{\"name\":\"运维\",\"confidence\":0.8},{\"name\":\"升级\",\"confidence\":0.9}]}";
        List<String> picked = AutoTagUseCase.parsePickedTags(raw, List.of("升级", "运维"), 0.75);
        assertEquals(List.of("运维", "升级"), picked);
    }

    @Test
    void returnsEmptyOnMalformedOrBlankOutput() {
        assertTrue(AutoTagUseCase.parsePickedTags(null, List.of("升级"), 0.75).isEmpty());
        assertTrue(AutoTagUseCase.parsePickedTags("not json", List.of("升级"), 0.75).isEmpty());
        assertTrue(AutoTagUseCase.parsePickedTags("{\"tags\":[]}", List.of("升级"), 0.75).isEmpty());
    }

    @Test
    void promptContainsCandidatesAndContent() {
        String prompt = AutoTagUseCase.buildPrompt("标题", "摘要", List.of("升级", "运维"));
        assertTrue(prompt.contains("升级"));
        assertTrue(prompt.contains("运维"));
        assertTrue(prompt.contains("标题"));
        assertTrue(prompt.contains("摘要"));
    }
}
