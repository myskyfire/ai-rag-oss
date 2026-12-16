package com.airag.domain.search.service;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 检索元数据能力注册表测试（P2.1）。
 */
class MetadataFieldRegistryTest {

    private final MetadataFieldRegistry registry = new MetadataFieldRegistry();

    @Test
    void shouldExposeFilterFieldsConsistentWithWhitelist() {
        Map<String, Object> capabilities = registry.buildCapabilities();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>) capabilities.get("filterFields");

        // 字段名与 SearchFilterWhitelist 一致
        for (Map<String, Object> field : fields) {
            String name = String.valueOf(field.get("field"));
            assertTrue(SearchFilterWhitelist.isFilterFieldWhitelisted(name),
                    "注册字段未在 whitelist 中: " + name);
        }
        // 每个字段的 operator 都在操作符白名单内
        for (Map<String, Object> field : fields) {
            @SuppressWarnings("unchecked")
            List<String> operators = (List<String>) field.get("operators");
            for (String operator : operators) {
                assertTrue(SearchFilterWhitelist.isFilterOperatorWhitelisted(operator),
                        "非法 operator: " + operator);
            }
        }
        assertEquals(10, fields.size());
    }

    @Test
    void shouldExposeSortFieldsConsistentWithWhitelist() {
        Map<String, Object> capabilities = registry.buildCapabilities();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>) capabilities.get("sortFields");
        for (Map<String, Object> field : fields) {
            assertTrue(SearchFilterWhitelist.isSortFieldWhitelisted(String.valueOf(field.get("field"))));
        }
        assertEquals(6, fields.size());
    }

    @Test
    void shouldMarkStrictRejectUnknown() {
        Map<String, Object> capabilities = registry.buildCapabilities();
        assertEquals(Boolean.TRUE, capabilities.get("strictRejectUnknown"));
        assertFalse(SearchFilterWhitelist.FILTER_OPERATOR_WHITELIST.isEmpty());
    }
}
