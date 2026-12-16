package com.airag.application.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 问题生成派生开关与参数解析单测（纯静态逻辑，不需要 Spring 上下文）。 */
class FaqQuestionUseCaseTest {

    @Test
    void enabledOnlyWhenExplicitlyTrue() {
        assertTrue(FaqQuestionUseCase.isFaqGenerationEnabled("{\"enableFaqGeneration\":true}"));
        assertFalse(FaqQuestionUseCase.isFaqGenerationEnabled("{\"enableFaqGeneration\":false}"));
        assertFalse(FaqQuestionUseCase.isFaqGenerationEnabled("{}"));
        assertFalse(FaqQuestionUseCase.isFaqGenerationEnabled(null));
        assertFalse(FaqQuestionUseCase.isFaqGenerationEnabled("not-json"));
    }

    @Test
    void maxQuestionsDefaultsToThreeAndIsClamped() {
        assertEquals(3, FaqQuestionUseCase.readMaxQuestions("{}"));
        assertEquals(3, FaqQuestionUseCase.readMaxQuestions(null));
        assertEquals(5, FaqQuestionUseCase.readMaxQuestions("{\"faqMaxQuestions\":99}"));
        assertEquals(1, FaqQuestionUseCase.readMaxQuestions("{\"faqMaxQuestions\":0}"));
        assertEquals(4, FaqQuestionUseCase.readMaxQuestions("{\"faqMaxQuestions\":4}"));
    }
}
