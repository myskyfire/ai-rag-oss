package com.airag.domain.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.airag.domain.faq.service.FaqDomainService;
import org.junit.jupiter.api.Test;

/**
 * 审批态词表统一测试：FAQ 旧词表（approved/pending/rejected）与统一词表
 * （published/in_review/draft）归一到同一判定，存量数据不迁移。
 */
class ReviewStatusVocabularyTest {

    @Test
    void reviewStatusAcceptsFaqLegacyAliases() {
        assertEquals(ReviewStatus.PUBLISHED, ReviewStatus.fromCode("approved"));
        assertEquals(ReviewStatus.IN_REVIEW, ReviewStatus.fromCode("pending"));
        assertEquals(ReviewStatus.DRAFT, ReviewStatus.fromCode("rejected"));
        // 统一词表原值
        assertEquals(ReviewStatus.PUBLISHED, ReviewStatus.fromCode("published"));
        assertEquals(ReviewStatus.IN_REVIEW, ReviewStatus.fromCode("in_review"));
        assertEquals(ReviewStatus.DRAFT, ReviewStatus.fromCode("draft"));
    }

    @Test
    void retrievableJudgeIsUnifiedAcrossVocabularies() {
        assertTrue(ReviewStatus.isRetrievable("published"));
        assertTrue(ReviewStatus.isRetrievable("approved"));   // 旧值仍可检索
        assertFalse(ReviewStatus.isRetrievable("in_review"));
        assertFalse(ReviewStatus.isRetrievable("pending"));
        assertFalse(ReviewStatus.isRetrievable("rejected"));
        assertFalse(ReviewStatus.isRetrievable("draft"));
    }

    @Test
    void faqDomainServiceNormalizesToUnifiedVocabulary() {
        assertEquals("published", FaqDomainService.normalizeReviewStatus("approved"));
        assertEquals("published", FaqDomainService.normalizeReviewStatus(null));
        assertEquals("in_review", FaqDomainService.normalizeReviewStatus("pending"));
        assertEquals("draft", FaqDomainService.normalizeReviewStatus("rejected"));
        assertEquals("published", FaqDomainService.normalizeReviewStatus("published"));
    }
}
