package com.airag.framework.config;

import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归护栏：Snowflake ID（19 位）序列化必须是字符串。
 *
 * <p>JavaScript Number.MAX_SAFE_INTEGER ≈ 9e15，19 位 ID 超过该值，
 * 若以数字返回，前端 JSON.parse 后末位精度丢失，导致 kbId/itemId 查不到记录。
 * 此测试在 Jackson2 → Jackson3 迁移前后都必须通过，防止全局 Long→String 行为回归。</p>
 */
class JacksonLongSerializationTest {

    @Test
    void snowflakeIdMustSerializeAsString() throws Exception {
        JsonMapper mapper = new JacksonConfig().primaryObjectMapper();

        String json = mapper.writeValueAsString(Map.of(
                "kbId", 2132664642982514691L,
                "itemId", 2132664642982514692L));

        assertTrue(json.contains("\"2132664642982514691\""),
                "19 位 kbId 必须序列化为字符串，实际: " + json);
        assertTrue(json.contains("\"2132664642982514692\""),
                "19 位 itemId 必须序列化为字符串，实际: " + json);
    }
}
