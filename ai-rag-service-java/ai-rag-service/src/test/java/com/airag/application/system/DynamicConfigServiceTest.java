package com.airag.application.system;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DynamicConfigServiceTest {

    private StringRedisTemplate redisTemplate;
    private DynamicConfigService service;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        service = new DynamicConfigService(redisTemplate);
    }

    @Test
    @DisplayName("默认关闭时所有读返回默认值，set 拒绝")
    void disabledReturnsDefault() {
        ReflectionTestUtils.setField(service, "enabled", false);
        assertEquals("def", service.get("k", "def"));
        assertTrue(service.getBoolean("k", true));
        assertEquals(0.5d, service.getDouble("k", 0.5d));
        assertEquals(7, service.getInt("k", 7));
        assertThrows(IllegalStateException.class, () -> service.set("k", "v"));
    }

    @Test
    @DisplayName("开启后未命中返回默认值")
    void enabledMissReturnsDefault() {
        ReflectionTestUtils.setField(service, "enabled", true);
        assertEquals("def", service.get("missing", "def"));
        assertFalse(service.getBoolean("missing", false));
    }

    @Test
    @DisplayName("开启后本地值生效于各类型读取")
    void localValuesTypedGetters() {
        ReflectionTestUtils.setField(service, "enabled", true);
        Map<String, String> local = new java.util.concurrent.ConcurrentHashMap<>();
        local.put("flag", "true");
        local.put("threshold", "0.75");
        local.put("count", "12");
        local.put("api_secret", "sensitive");
        ReflectionTestUtils.setField(service, "local", local);
        assertTrue(service.getBoolean("flag", false));
        assertEquals(0.75d, service.getDouble("threshold", 0.1d));
        assertEquals(12, service.getInt("count", 0));
        assertEquals(0.1d, service.getDouble("bad", 0.1d), "非法数字应回退默认");
    }

    @Test
    @DisplayName("页面开关：不受 enabled 总闸限制，Redis 命中优先，未命中用默认值")
    void switchesWorkWithoutHotReloadEnabled() {
        ReflectionTestUtils.setField(service, "enabled", false);
        // 未配置 → 默认值
        assertFalse(service.getBooleanSwitch("rag.ask.multimodal-enabled", false));
        assertEquals(9, service.getIntSwitch("rag.ask.multimodal-max-images", 9));
        // Redis 命中 → 覆盖默认值
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.HashOperations<String, Object, Object> hash =
            mock(org.springframework.data.redis.core.HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hash);
        when(hash.get("rag:dynamic-config", "rag.ask.multimodal-enabled")).thenReturn("true");
        when(hash.get("rag:dynamic-config", "rag.ask.multimodal-max-images")).thenReturn("6");
        when(hash.get("rag:dynamic-config", "rag.ask.multimodal-max-bytes")).thenReturn("not-a-number");
        assertTrue(service.getBooleanSwitch("rag.ask.multimodal-enabled", false));
        assertEquals(6, service.getIntSwitch("rag.ask.multimodal-max-images", 9));
        // 非法数字回退默认
        assertEquals(99, service.getIntSwitch("rag.ask.multimodal-max-bytes", 99));
    }

    @Test
    @DisplayName("快照对敏感 key 脱敏")
    void snapshotMasksSecrets() {
        ReflectionTestUtils.setField(service, "enabled", true);
        Map<String, String> local = new java.util.concurrent.ConcurrentHashMap<>();
        local.put("rag.answer.refuse-threshold", "0.3");
        local.put("rag.secrets.api_key", "supersecret");
        ReflectionTestUtils.setField(service, "local", local);
        Map<String, String> snap = service.snapshot();
        assertEquals("0.3", snap.get("rag.answer.refuse-threshold"));
        assertEquals("***", snap.get("rag.secrets.api_key"));
    }
}
