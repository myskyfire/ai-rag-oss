package com.airag.application.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 外部 MCP Client 降级与开关逻辑单测（不建立真实连接）。 */
class ExternalMcpClientManagerTest {

    private ExternalMcpServerService serverService;
    private ExternalMcpClientManager manager;

    @BeforeEach
    void setUp() {
        serverService = mock(ExternalMcpServerService.class);
        manager = new ExternalMcpClientManager(serverService);
        lenient().when(serverService.configVersion()).thenReturn(0L);
        lenient().when(serverService.statusView()).thenReturn(List.of());
    }

    @Test
    void disabledByDefaultReturnsNoCallbacksAndSkipsAllConnections() {
        ReflectionTestUtils.setField(manager, "enabled", false);

        assertEquals(0, manager.externalToolCallbacks().length);
        assertFalse(manager.isEnabled());

        Map<String, Object> status = manager.status();
        assertEquals(false, status.get("enabled"));
        assertEquals(0, status.get("connectedClients"));

        verify(serverService, never()).activeDefinitions();
    }

    @Test
    void disabledRefreshReportsDisabledWithoutTouchingServerList() {
        ReflectionTestUtils.setField(manager, "enabled", false);
        Map<String, Object> result = manager.refresh();
        assertEquals(false, result.get("enabled"));
        assertNotNull(result.get("message"));
        verify(serverService, never()).activeDefinitions();
    }

    @Test
    void enabledWithNoServersReturnsEmptyCallbacks() {
        ReflectionTestUtils.setField(manager, "enabled", true);
        ReflectionTestUtils.setField(manager, "connectTimeoutMs", 5000);
        when(serverService.activeDefinitions()).thenReturn(List.of());

        Map<String, Object> result = manager.refresh();
        assertEquals(true, result.get("enabled"));
        assertEquals(0, result.get("configured"));
        assertEquals(0, result.get("connected"));
        assertEquals(0, manager.externalToolCallbacks().length);
    }
}
