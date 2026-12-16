package com.airag.infrastructure.gateway;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 Python 响应中的 Hutool JSONNull / JSONObject / JSONArray 会归一为纯 JDK 类型，
 * 避免 Jackson 序列化 JSONNull 时因无属性而抛出 InvalidDefinitionException。
 */
class HutoolPythonHttpInvokerSanitizeTest {

    private Object invokeConvert(String json) throws Exception {
        HutoolPythonHttpInvoker invoker = new HutoolPythonHttpInvoker();
        Method method = HutoolPythonHttpInvoker.class.getDeclaredMethod("convert", Object.class);
        method.setAccessible(true);
        Object parsed = cn.hutool.json.JSONUtil.parseObj(json);
        return method.invoke(invoker, parsed);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldConvertJsonNullToJavaNull() throws Exception {
        Object result = invokeConvert("{\"nodes\":[{\"source_namespace\":null}],\"count\":1}");

        Map<String, Object> map = (Map<String, Object>) result;
        List<Object> nodes = (List<Object>) map.get("nodes");
        Map<String, Object> node = (Map<String, Object>) nodes.get(0);
        assertNull(node.get("source_namespace"));
        assertEquals(1, map.get("count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldConvertNestedArraysAndObjectsToPlainJdkTypes() throws Exception {
        Object result = invokeConvert("{\"edges\":[{\"source\":\"a\",\"target\":\"b\",\"relation\":\"dependsOn\"}]}");

        Map<String, Object> map = (Map<String, Object>) result;
        List<Object> edges = (List<Object>) map.get("edges");
        Map<String, Object> edge = (Map<String, Object>) edges.get(0);
        assertTrue(edge.get("source") instanceof String);
        assertEquals("dependsOn", edge.get("relation"));
        // 归一后不得残留任何 Hutool JSON 类型
        assertNoHutoolType(map);
    }

    private void assertNoHutoolType(Object value) {
        assertTrue(!(value instanceof cn.hutool.json.JSONObject)
                && !(value instanceof cn.hutool.json.JSONArray)
                && !(value instanceof cn.hutool.json.JSONNull), "unexpected hutool json type: " + value);
    }
}
