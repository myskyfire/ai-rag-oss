package com.airag.infrastructure.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 指数退避计算单测（元数据体系与失败处理方案 §3）。 */
class IndexOutboxEventRepositoryRetryTest {

    @Test
    void exponentialBackoffDoublesEachRetry() {
        assertEquals(2, IndexOutboxEventRepository.computeRetryDelayMinutes(0, 2.0, 2.0, 30));
        assertEquals(4, IndexOutboxEventRepository.computeRetryDelayMinutes(1, 2.0, 2.0, 30));
        assertEquals(8, IndexOutboxEventRepository.computeRetryDelayMinutes(2, 2.0, 2.0, 30));
        assertEquals(16, IndexOutboxEventRepository.computeRetryDelayMinutes(3, 2.0, 2.0, 30));
    }

    @Test
    void backoffIsCapped() {
        assertEquals(30, IndexOutboxEventRepository.computeRetryDelayMinutes(10, 2.0, 2.0, 30));
    }

    @Test
    void configurableBaseAndMultiplier() {
        assertEquals(5, IndexOutboxEventRepository.computeRetryDelayMinutes(0, 5.0, 3.0, 60));
        assertEquals(15, IndexOutboxEventRepository.computeRetryDelayMinutes(1, 5.0, 3.0, 60));
    }
}
