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
        // 单一事实源：注册字段数与白名单一致，且双向覆盖（注册 ⊆ 白名单上面的循环已校验）
        assertEquals(SearchFilterWhitelist.FILTER_WHITELIST.size(), fields.size());
        for (String whitelisted : SearchFilterWhitelist.FILTER_WHITELIST) {
            assertTrue(fields.stream().anyMatch(f -> whitelisted.equals(String.valueOf(f.get("field")))),
                    "白名单字段未注册到能力清单: " + whitelisted);
        }
    }

    @Test
    void shouldExposeSortFieldsConsistentWithWhitelist() {
        Map<String, Object> capabilities = registry.buildCapabilities();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>) capabilities.get("sortFields");
        for (Map<String, Object> field : fields) {
            assertTrue(SearchFilterWhitelist.isSortFieldWhitelisted(String.valueOf(field.get("field"))));
        }
        // 单一事实源：排序字段数与白名单一致，且双向覆盖
        assertEquals(SearchFilterWhitelist.SORT_WHITELIST.size(), fields.size());
        for (String whitelisted : SearchFilterWhitelist.SORT_WHITELIST) {
            assertTrue(fields.stream().anyMatch(f -> whitelisted.equals(String.valueOf(f.get("field")))),
                    "白名单排序字段未注册到能力清单: " + whitelisted);
        }
    }

    @Test
    void shouldMarkStrictRejectUnknown() {
        Map<String, Object> capabilities = registry.buildCapabilities();
        assertEquals(Boolean.TRUE, capabilities.get("strictRejectUnknown"));
        assertFalse(SearchFilterWhitelist.FILTER_OPERATOR_WHITELIST.isEmpty());
    }
}
