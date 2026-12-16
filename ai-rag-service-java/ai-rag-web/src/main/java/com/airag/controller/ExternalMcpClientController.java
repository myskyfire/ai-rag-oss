package com.airag.controller;

import com.airag.application.mcp.client.ExternalMcpClientManager;
import com.airag.application.mcp.client.ExternalMcpServerService;
import com.airag.application.mcp.client.ExternalMcpServerVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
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
 * 外部 MCP Client 管理接口（L3 侧载：挂载社区外部工具）。
 *
 * <p>CRUD / 连接测试 / 重连 / 状态查询仅管理员可用——这是全局配置，影响所有用户的
 * Chatbot 工具集。</p>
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
        return ApiResponse.fail("403", "仅管理员可管理外部 MCP Server", TraceIdHolder.getOrCreate());
    }

    /** 列出外部 MCP Server（管理员）。 */
    @GetMapping("/servers")
    public ApiResponse<?> list() {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        return ApiResponse.success(service.list(), TraceIdHolder.getOrCreate());
    }

    /** 新增（管理员）。 */
    @PostMapping("/servers")
    public ApiResponse<?> create(@RequestBody ExternalMcpServerService.Command cmd) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.create(cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 更新（管理员）。 */
    @PutMapping("/servers/{serverId}")
    public ApiResponse<?> update(@PathVariable String serverId,
                                 @RequestBody ExternalMcpServerService.Command cmd) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        try {
            return ApiResponse.success(service.update(serverId, cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 删除（管理员）。 */
    @DeleteMapping("/servers/{serverId}")
    public ApiResponse<?> delete(@PathVariable String serverId) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        boolean ok = service.delete(serverId);
        return ok
            ? ApiResponse.success(Map.of("deleted", true), TraceIdHolder.getOrCreate())
            : ApiResponse.fail("404", "外部 MCP Server 不存在", TraceIdHolder.getOrCreate());
    }

    /** 测试单台 server 连通性（管理员，不污染缓存）。 */
    @PostMapping("/servers/{serverId}/test")
    public ApiResponse<?> test(@PathVariable String serverId) {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        var def = service.definitionById(serverId);
        if (def == null) {
            return ApiResponse.fail("404", "外部 MCP Server 不存在", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> result = manager.testConnection(def);
        service.updateStatus(serverId, (String) result.get("status"), (String) result.get("error"));
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 强制重连并重建工具缓存（管理员）。 */
    @PostMapping("/refresh")
    public ApiResponse<?> refresh() {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        LOGGER.info("【外部MCP】管理员触发重连");
        return ApiResponse.success(manager.refresh(), TraceIdHolder.getOrCreate());
    }

    /** 当前连接状态快照（管理员）。 */
    @GetMapping("/status")
    public ApiResponse<?> status() {
        if (!PermissionHelper.isAdmin()) {
            return forbidden();
        }
        return ApiResponse.success(manager.status(), TraceIdHolder.getOrCreate());
    }
}
