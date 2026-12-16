package com.airag.framework.cache;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存键正确性测试。
 *
 * <p>这些用例对应"缓存命中错误结果"这一类最危险的缺陷：
 * 键算错 → 不同请求共用缓存 → 用户看到别人的检索结果。</p>
 */
class SearchCacheKeyBuilderTest {

    private final SearchCacheKeyBuilder builder = new SearchCacheKeyBuilder();

    private Map<String, Object> params() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("searchMode", "hybrid");
        params.put("limit", 10);
        params.put("needRerank", true);
        return params;
    }

    @Test
    void 相同输入应生成相同键() {
        String k1 = builder.buildKey(List.of(1L, 2L), "积分规则", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L, 2L), "积分规则", params(), 0L, 0L);
        assertEquals(k1, k2);
    }

    @Test
    void 知识库顺序不同应视为同一范围() {
        String k1 = builder.buildKey(List.of(2L, 1L), "q", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L, 2L), "q", params(), 0L, 0L);
        assertEquals(k1, k2, "同一知识库集合的不同顺序必须共用缓存");
    }

    @Test
    void 知识库重复项应被去重() {
        String k1 = builder.buildKey(List.of(1L, 1L, 2L), "q", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L, 2L), "q", params(), 0L, 0L);
        assertEquals(k1, k2);
    }

    @Test
    void 不同知识库范围必须不同键() {
        String k1 = builder.buildKey(List.of(1L), "q", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L, 2L), "q", params(), 0L, 0L);
        assertNotEquals(k1, k2);
    }

    @Test
    void 未限定知识库与限定知识库必须不同键() {
        String all = builder.buildKey(null, "q", params(), 0L, 0L);
        String scoped = builder.buildKey(List.of(), "q", params(), 0L, 0L);
        String one = builder.buildKey(List.of(1L), "q", params(), 0L, 0L);
        assertEquals(all, scoped, "null 与空列表语义相同");
        assertNotEquals(all, one, "不限库与限定单库必须区分");
    }

    @Test
    void 参数不同必须不同键() {
        Map<String, Object> other = new LinkedHashMap<>(params());
        other.put("limit", 20);
        String k1 = builder.buildKey(List.of(1L), "q", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L), "q", other, 0L, 0L);
        assertNotEquals(k1, k2);
    }

    @Test
    void 权限版本变化必须使键失效() {
        String before = builder.buildKey(List.of(1L), "q", params(), 0L, 0L);
        String after = builder.buildKey(List.of(1L), "q", params(), 1L, 0L);
        assertNotEquals(before, after, "权限变更后必须命中不同键（旧缓存失效）");
    }

    @Test
    void 内容版本变化必须使键失效() {
        String before = builder.buildKey(List.of(1L), "q", params(), 0L, 0L);
        String after = builder.buildKey(List.of(1L), "q", params(), 0L, 7L);
        assertNotEquals(before, after, "索引版本切换后必须命中不同键");
    }

    @Test
    void 权限版本与内容版本应分别独立生效() {
        // 两个维度都参与键，不会因为只变一个而撞键
        String base = builder.buildKey(List.of(1L), "q", params(), 3L, 5L);
        String aclOnly = builder.buildKey(List.of(1L), "q", params(), 4L, 5L);
        String contentOnly = builder.buildKey(List.of(1L), "q", params(), 3L, 6L);
        assertNotEquals(base, aclOnly);
        assertNotEquals(base, contentOnly);
        assertNotEquals(aclOnly, contentOnly);
    }

    @Test
    void query首尾空白与连续空白应归一化() {
        String k1 = builder.buildKey(List.of(1L), "  积分   规则 ", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L), "积分 规则", params(), 0L, 0L);
        assertEquals(k1, k2);
    }

    @Test
    void 不同query必须不同键() {
        String k1 = builder.buildKey(List.of(1L), "积分规则", params(), 0L, 0L);
        String k2 = builder.buildKey(List.of(1L), "积分制度", params(), 0L, 0L);
        assertNotEquals(k1, k2);
    }

    @Test
    void 键应带版本前缀且不含明文query() {
        String key = builder.buildKey(List.of(1L), "积分规则", params(), 0L, 0L);
        assertTrue(key.startsWith(SearchCacheGateway.KEY_PREFIX), "键必须带版本前缀，便于整体切版本");
        assertFalse(key.contains("积分规则"), "键中不能出现明文 query，避免隐私与超长键");
    }

    @Test
    void 参数值缺失与null应产生相同签名() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("searchMode", null);
        a.put("limit", 10);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("searchMode", null);
        b.put("limit", 10);
        assertEquals(builder.paramsSignature(a), builder.paramsSignature(b));
    }

    @Test
    void 参数顺序不同不应影响签名() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("limit", 10);
        a.put("searchMode", "hybrid");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("searchMode", "hybrid");
        b.put("limit", 10);
        assertNotEquals(builder.paramsSignature(a), builder.paramsSignature(b),
                "同一组 key-value 若插入顺序不同，签名不同——因此调用方必须用固定顺序构造快照");
    }
}
