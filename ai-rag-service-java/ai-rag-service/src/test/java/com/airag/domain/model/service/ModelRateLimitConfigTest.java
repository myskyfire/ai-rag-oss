package com.airag.domain.model.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ModelRateLimitConfig} 单元测试。
 *
 * <p>限流值来自自由 JSON 字符串，畸形输入必须 fail-open（返回 0 = 不限流），
 * 绝不因配置格式问题影响入库/检索主链路。</p>
 */
class ModelRateLimitConfigTest {

    @Test
    @DisplayName("标准 JSON 能解析并发上限与 QPS")
    void parseStandard() {
        String ext = "{\"temperature\":0.7,\"maxConcurrency\":4,\"qps\":10}";
        assertEquals(4, ModelRateLimitConfig.maxConcurrency(ext));
        assertEquals(10, ModelRateLimitConfig.qps(ext));
    }

    @Test
    @DisplayName("单引号与带空格的键值能解析")
    void parseSingleQuoted() {
        String ext = "{ 'maxConcurrency' : 8, 'qps' : 20 }";
        assertEquals(8, ModelRateLimitConfig.maxConcurrency(ext));
        assertEquals(20, ModelRateLimitConfig.qps(ext));
    }

    @Test
    @DisplayName("null / 空串 / 未配置字段返回 0")
    void absent() {
        assertEquals(0, ModelRateLimitConfig.maxConcurrency(null));
        assertEquals(0, ModelRateLimitConfig.qps(""));
        assertEquals(0, ModelRateLimitConfig.maxConcurrency("   "));
        assertEquals(0, ModelRateLimitConfig.maxConcurrency("{\"temperature\":0.7}"));
    }

    @Test
    @DisplayName("负数与非数字回退 0")
    void negativeAndNonNumeric() {
        assertEquals(0, ModelRateLimitConfig.maxConcurrency("{\"maxConcurrency\":-5}"));
        assertEquals(0, ModelRateLimitConfig.qps("{\"qps\":abc}"));
    }

    @Test
    @DisplayName("畸形 JSON 不抛异常")
    void malformed() {
        assertEquals(0, ModelRateLimitConfig.maxConcurrency("not json"));
        assertEquals(0, ModelRateLimitConfig.qps("{broken"));
    }

    @Test
    @DisplayName("字段名前缀相同不误取")
    void noPrefixMatch() {
        assertEquals(0, ModelRateLimitConfig.maxConcurrency("{\"myMaxConcurrency\":4}"));
    }
}
