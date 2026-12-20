package com.airag.application.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

/** 外部 MCP Client 降级、开关与团队隔离单测（不建立真实连接）。 */
class ExternalMcpClientManagerTest {

    private static final Long TEAM_A = 1001L;
    private static final Long TEAM_B = 2002L;

    private ExternalMcpServerService serverService;
    private ExternalMcpClientManager manager;

    @BeforeEach
    void setUp() {
        serverService = mock(ExternalMcpServerService.class);
        manager = new ExternalMcpClientManager(serverService);
        lenient().when(serverService.configVersion(org.mockito.ArgumentMatchers.anyLong())).thenReturn(0L);
        lenient().when(serverService.statusView(org.mockito.ArgumentMatchers.anyLong())).thenReturn(List.of());
    }

    @Test
    void disabledByDefaultReturnsNoCallbacksAndSkipsAllConnections() {
        ReflectionTestUtils.setField(manager, "enabled", false);

        assertEquals(0, manager.externalToolCallbacks(TEAM_A).length);
        assertFalse(manager.isEnabled());

        Map<String, Object> status = manager.status(TEAM_A);
        assertEquals(false, status.get("enabled"));
        assertEquals(0, status.get("connectedClients"));

        verify(serverService, never()).activeDefinitions(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void disabledRefreshReportsDisabledWithoutTouchingServerList() {
        ReflectionTestUtils.setField(manager, "enabled", false);
        Map<String, Object> result = manager.refresh(TEAM_A);
        assertEquals(false, result.get("enabled"));
        assertNotNull(result.get("message"));
        verify(serverService, never()).activeDefinitions(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void enabledWithNoServersReturnsEmptyCallbacks() {
        ReflectionTestUtils.setField(manager, "enabled", true);
        ReflectionTestUtils.setField(manager, "connectTimeoutMs", 5000);
        when(serverService.activeDefinitions(TEAM_A)).thenReturn(List.of());

        Map<String, Object> result = manager.refresh(TEAM_A);
        assertEquals(true, result.get("enabled"));
        assertEquals(0, result.get("configured"));
        assertEquals(0, result.get("connected"));
        assertEquals(0, manager.externalToolCallbacks(TEAM_A).length);
    }

    /** 团队隔离：teamId 为 null（旧 admin 身份）绝不取任何外部工具。 */
    @Test
    void nullTeamNeverLoadsExternalTools() {
        ReflectionTestUtils.setField(manager, "enabled", true);

        assertEquals(0, manager.externalToolCallbacks(null).length);
        verify(serverService, never()).configVersion(org.mockito.ArgumentMatchers.anyLong());

        Map<String, Object> refresh = manager.refresh(null);
        assertNotNull(refresh.get("message"));
        assertTrue(refresh.containsKey("enabled"));
    }

    /** 团队隔离：两个团队的工具缓存互不影响——B 团队未配置时不会拿到 A 团队的 server。 */
    @Test
    void teamsAreIsolatedByBucket() {
        ReflectionTestUtils.setField(manager, "enabled", true);
        ReflectionTestUtils.setField(manager, "connectTimeoutMs", 5000);
        when(serverService.activeDefinitions(TEAM_A)).thenReturn(List.of());
        when(serverService.activeDefinitions(TEAM_B)).thenReturn(List.of());

        manager.refresh(TEAM_A);
        manager.refresh(TEAM_B);

        // 各自状态互不串：connectedClients 都是 0（都没有真实连接）
        assertEquals(0, ((Number) manager.status(TEAM_A).get("connectedClients")).intValue());
        assertEquals(0, ((Number) manager.status(TEAM_B).get("connectedClients")).intValue());
        // 两次 refresh 分别只查了各自团队的 server 列表
        verify(serverService).activeDefinitions(TEAM_A);
        verify(serverService).activeDefinitions(TEAM_B);
    }
}
