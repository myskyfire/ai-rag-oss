package com.airag.domain.model.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ModelFailoverConfig} 单元测试。
 *
 * <p>备用模型编码来自自由 JSON 字符串，必须覆盖畸形输入，确保解析失败时 fail-open（返回 null，
 * 不启用主备），绝不因为配置格式问题影响主链路。</p>
 */
class ModelFailoverConfigTest {

    @Test
    @DisplayName("标准 JSON 双引号能解析")
    void parseDoubleQuoted() {
        assertEquals("gpt-4o-mini",
                ModelFailoverConfig.fallbackModelCode("{\"fallbackModelCode\":\"gpt-4o-mini\",\"x\":1}"));
    }

    @Test
    @DisplayName("单引号与带空格的键值能解析")
    void parseSingleQuotedWithSpaces() {
        assertEquals("qwen-plus",
                ModelFailoverConfig.fallbackModelCode("{ 'fallbackModelCode' : 'qwen-plus' }"));
    }

    @Test
    @DisplayName("null 与空串返回 null")
    void nullAndBlank() {
        assertNull(ModelFailoverConfig.fallbackModelCode(null));
        assertNull(ModelFailoverConfig.fallbackModelCode(""));
        assertNull(ModelFailoverConfig.fallbackModelCode("   "));
    }

    @Test
    @DisplayName("未配置该字段返回 null")
    void fieldAbsent() {
        assertNull(ModelFailoverConfig.fallbackModelCode("{\"primary\":\"a\",\"retries\":3}"));
    }

    @Test
    @DisplayName("非 JSON 垃圾串返回 null，不抛异常")
    void malformedInput() {
        assertNull(ModelFailoverConfig.fallbackModelCode("not a json at all"));
        assertNull(ModelFailoverConfig.fallbackModelCode("{broken"));
    }

    @Test
    @DisplayName("空值返回 null")
    void emptyValue() {
        assertNull(ModelFailoverConfig.fallbackModelCode("{\"fallbackModelCode\":\"\"}"));
    }

    @Test
    @DisplayName("字段名前缀相同但不完全匹配不误取")
    void noPrefixMatch() {
        assertNull(ModelFailoverConfig.fallbackModelCode("{\"myFallbackModelCode\":\"x\"}"));
    }
}
