package com.airag.controller;

import com.airag.application.mcp.client.ExternalMcpClientManager;
import com.airag.application.mcp.client.ExternalMcpServerService;
import com.airag.application.mcp.client.ExternalMcpServerVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部 MCP Client 管理接口（团队级：各团队维护自己的 Chat 外部工具集）。
 *
 * <p>CRUD / 连接测试 / 重连 / 状态查询均为团队 ADMIN+（owner/admin）可用，
 * 且强制按当前工作空间 teamId 隔离——接口不接收 teamId 参数，一律从登录态取，
 * 防止跨团队读写。</p>
 */
@RestController
@RequestMapping("/rag/mcp-client")
public class ExternalMcpClientController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalMcpClientController.class);

    private final ExternalMcpServerService service;
    private final ExternalMcpClientManager manager;

    public ExternalMcpClientController(ExternalMcpServerService service, ExternalMcpClientManager manager) {
        this.service = service;
        this.manager = manager;
    }

    private ApiResponse<Object> forbidden() {
        return ApiResponse.fail("403", "仅团队管理员及以上可管理外部 MCP Server", TraceIdHolder.getOrCreate());
    }

    private ApiResponse<Object> noTeam() {
        return ApiResponse.fail("400", "无法确定当前工作空间团队", TraceIdHolder.getOrCreate());
    }

    /** 当前团队上下文：团队 ADMIN+ 且有明确 teamId 才放行。 */
    private boolean canManage() {
        return PermissionHelper.isTeamAdmin() && PermissionHelper.getCurrentUserTeamId() != null;
    }

    /** 列出当前团队的外部 MCP Server（团队 ADMIN+）。 */
    @GetMapping("/servers")
    public ApiResponse<?> list() {
        if (!canManage()) {
            return forbidden();
        }
        return ApiResponse.success(service.list(PermissionHelper.getCurrentUserTeamId()), TraceIdHolder.getOrCreate());
    }

    /** 新增（团队 ADMIN+）。 */
    @PostMapping("/servers")
    public ApiResponse<?> create(@RequestBody ExternalMcpServerService.Command cmd) {
        if (!canManage()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.create(PermissionHelper.getCurrentUserTeamId(), cmd),
                    TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 更新（团队 ADMIN+，按 teamId+serverId 定位）。 */
    @PutMapping("/servers/{serverId}")
    public ApiResponse<?> update(@PathVariable String serverId,
                                 @RequestBody ExternalMcpServerService.Command cmd) {
        if (!canManage()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.update(PermissionHelper.getCurrentUserTeamId(), serverId, cmd),
                    TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 删除（团队 ADMIN+）。 */
    @DeleteMapping("/servers/{serverId}")
    public ApiResponse<?> delete(@PathVariable String serverId) {
        if (!canManage()) {
            return forbidden();
        }
        boolean ok = service.delete(PermissionHelper.getCurrentUserTeamId(), serverId);
        return ok
            ? ApiResponse.success(Map.of("deleted", true), TraceIdHolder.getOrCreate())
            : ApiResponse.fail("404", "外部 MCP Server 不存在", TraceIdHolder.getOrCreate());
    }

    /** 测试单台 server 连通性（团队 ADMIN+，不污染缓存，且只能测本团队的 server）。 */
    @PostMapping("/servers/{serverId}/test")
    public ApiResponse<?> test(@PathVariable String serverId) {
        if (!canManage()) {
            return forbidden();
        }
        Long teamId = PermissionHelper.getCurrentUserTeamId();
        var def = service.definitionById(teamId, serverId);
        if (def == null) {
            return ApiResponse.fail("404", "外部 MCP Server 不存在", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> result = manager.testConnection(def);
        service.updateStatus(teamId, serverId, (String) result.get("status"), (String) result.get("error"));
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 强制重连并重建本团队工具缓存（团队 ADMIN+）。 */
    @PostMapping("/refresh")
    public ApiResponse<?> refresh() {
        if (!canManage()) {
            return forbidden();
        }
        LOGGER.info("【外部MCP】团队管理员触发重连 | teamId={}", PermissionHelper.getCurrentUserTeamId());
        return ApiResponse.success(manager.refresh(PermissionHelper.getCurrentUserTeamId()), TraceIdHolder.getOrCreate());
    }

    /** 当前团队连接状态快照（团队 ADMIN+）。 */
    @GetMapping("/status")
    public ApiResponse<?> status() {
        if (!canManage()) {
            return forbidden();
        }
        return ApiResponse.success(manager.status(PermissionHelper.getCurrentUserTeamId()), TraceIdHolder.getOrCreate());
    }
}
