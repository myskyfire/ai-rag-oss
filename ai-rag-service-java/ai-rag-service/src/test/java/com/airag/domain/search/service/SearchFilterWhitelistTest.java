package com.airag.domain.search.service;

import com.airag.common.exception.BizException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 检索过滤白名单严格校验测试（P2.1）。
 */
class SearchFilterWhitelistTest {

    @Test
    void shouldAcceptWhitelistedFilterFields() {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("tags", List.of("升级"));
        filters.put("status", "published");
        filters.put("extAttrs", Map.of("severity", "P0"));
        assertDoesNotThrow(() -> SearchFilterWhitelist.validateFilterMap(filters));
    }

    @Test
    void shouldRejectUnknownFilterField() {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("secretField", "should-not-pass");
        BizException e = assertThrows(BizException.class,
                () -> SearchFilterWhitelist.validateFilterMap(filters));
        assertTrue(e.getMessage().contains("secretField"));
    }

    @Test
    void shouldRejectUnknownOperatorInListContract() {
        List<Map<String, Object>> filters = List.of(Map.of(
                "field", "tags", "operator", "regex", "value", "x"));
        BizException e = assertThrows(BizException.class,
                () -> SearchFilterWhitelist.validateFilterList(filters));
        assertTrue(e.getMessage().contains("regex"));
    }

    @Test
    void shouldAcceptWhitelistedOperatorsInListContract() {
        List<Map<String, Object>> filters = List.of(
                Map.of("field", "tags", "operator", "contains", "value", "升级"),
                Map.of("field", "status", "operator", "eq", "value", "published"),
                Map.of("field", "createdAtRange", "operator", "range",
                        "value", Map.of("from", "2026-01-01", "to", "2026-01-31")));
        assertDoesNotThrow(() -> SearchFilterWhitelist.validateFilterList(filters));
    }
}
