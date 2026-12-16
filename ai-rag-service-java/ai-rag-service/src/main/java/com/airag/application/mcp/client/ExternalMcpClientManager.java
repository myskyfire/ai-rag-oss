package com.airag.application.mcp.client;

import com.airag.application.mcp.client.ExternalMcpServerService.ServerDefinition;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 外部 MCP Client 管理器（L3 侧载：本项目作为 MCP client 挂载社区外部工具）。
 *
 * <p>与 {@code McpToolConfig}（本项目作为 MCP Server 对外暴露工具）方向相反：
 * 本类读取 DB 中启用的外部 MCP Server 配置，经 Streamable HTTP 建立
 * {@link McpSyncClient} 连接，把外部工具转成 Spring AI {@link ToolCallback}，
 * 合并进 Chatbot Agent 的工具集，使 LLM 可调用社区外部工具。</p>
 *
 * <p>可靠性设计（对齐项目"旁路失败不阻断主流程"惯例）：</p>
 * <ul>
 *   <li>总开关 {@code rag.mcp.client.enabled} 默认关闭，关闭时不建立任何连接；</li>
 *   <li>懒加载 + 缓存：首次取工具时连接，成功后缓存 client 与工具，避免每请求重连；</li>
 *   <li>单个 server 连接失败只降级该 server（记状态 + WARN），不影响其它 server；</li>
 *   <li>连接/重连在任何异常下都不向调用方抛出，Chatbot 无外部工具也能正常工作。</li>
 * </ul>
 *
 * <p>依赖均为 Spring AI 2.1.0 / MCP SDK 2.2.0 传递依赖，无需新增 Maven 依赖。</p>
 *
 * @author Copilot
 * @since 2026-12-16
 */
@Component
public class ExternalMcpClientManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalMcpClientManager.class);

    private final ExternalMcpServerService serverService;

    @Value("${rag.mcp.client.enabled:false}")
    private boolean enabled;

    @Value("${rag.mcp.client.connect-timeout-ms:5000}")
    private int connectTimeoutMs;

    /** 缓存：serverId -> 已连接的 client。 */
    private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();
    /** 缓存的聚合工具，随配置版本失效。 */
    private volatile List<ToolCallback> cachedCallbacks = List.of();
    private volatile long cachedConfigVersion = -1;
    private final AtomicLong refreshSerial = new AtomicLong();

    public ExternalMcpClientManager(ExternalMcpServerService serverService) {
        this.serverService = serverService;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 返回当前可用的外部工具集合（供 Chatbot Agent 合并）。
     *
     * <p>开关关闭或连接失败时返回空列表，绝不抛异常。</p>
     */
    public ToolCallback[] externalToolCallbacks() {
        if (!enabled) {
            return new ToolCallback[0];
        }
        try {
            ensureConnected();
            List<ToolCallback> snapshot = cachedCallbacks;
            return snapshot.toArray(new ToolCallback[0]);
        } catch (Exception e) {
            LOGGER.warn("【外部MCP】获取工具失败，降级为空 | msg={}", e.getMessage());
            return new ToolCallback[0];
        }
    }

    /** 强制刷新连接与工具（管理页"重连"触发）。 */
    public synchronized Map<String, Object> refresh() {
        long serial = refreshSerial.incrementAndGet();
        closeAllClients();
        cachedCallbacks = List.of();
        cachedConfigVersion = -1;
        Map<String, Object> result = new LinkedHashMap<>();
        if (!enabled) {
            result.put("enabled", false);
            result.put("message", "外部 MCP Client 未启用（rag.mcp.client.enabled=false）");
            return result;
        }
        List<ServerDefinition> defs = serverService.activeDefinitions();
        int connected = 0;
        List<Map<String, Object>> details = new ArrayList<>();
        for (ServerDefinition def : defs) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("serverId", def.serverId());
            one.put("name", def.name());
            one.put("url", def.url());
            try {
                McpSyncClient client = connect(def);
                clients.put(def.serverId(), client);
                int toolCount = client.listTools().tools().size();
                serverService.updateStatus(def.serverId(), "connected", null);
                one.put("status", "connected");
                one.put("tools", toolCount);
                connected++;
                LOGGER.info("【外部MCP】连接成功 | serverId={} | name={} | tools={}",
                        def.serverId(), def.name(), toolCount);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                serverService.updateStatus(def.serverId(), "failed", msg);
                one.put("status", "failed");
                one.put("error", msg);
                LOGGER.warn("【外部MCP】连接失败（已降级）| serverId={} | name={} | msg={}",
                        def.serverId(), def.name(), msg);
            }
            details.add(one);
        }
        // 重建聚合工具
        rebuildCallbacks();
        result.put("enabled", true);
        result.put("configured", defs.size());
        result.put("connected", connected);
        result.put("serial", serial);
        result.put("details", details);
        return result;
    }

    /** 当前连接状态快照（管理页展示，不触发连接）。 */
    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        result.put("connectedClients", clients.size());
        result.put("cachedTools", cachedCallbacks.size());
        result.put("configVersion", cachedConfigVersion);
        result.put("servers", serverService.statusView());
        return result;
    }

    private synchronized void ensureConnected() {
        long version = serverService.configVersion();
        if (cachedConfigVersion == version && !cachedCallbacks.isEmpty()) {
            return;
        }
        // 配置版本变化：重连
        if (cachedConfigVersion != version) {
            refresh();
        }
    }

    private void rebuildCallbacks() {
        if (clients.isEmpty()) {
            cachedCallbacks = List.of();
            return;
        }
        List<ToolCallback> aggregated = new ArrayList<>();
        SyncMcpToolCallbackProvider provider = SyncMcpToolCallbackProvider.builder()
                .mcpClients(new ArrayList<>(clients.values()))
                .build();
        Collections.addAll(aggregated, provider.getToolCallbacks());
        cachedCallbacks = List.copyOf(aggregated);
        cachedConfigVersion = serverService.configVersion();
        LOGGER.info("【外部MCP】工具聚合完成 | servers={} | tools={}", clients.size(), aggregated.size());
    }

    private McpSyncClient connect(ServerDefinition def) {
        HttpClientStreamableHttpTransport.Builder transportBuilder =
                HttpClientStreamableHttpTransport.builder(def.url())
                        .connectTimeout(Duration.ofMillis(connectTimeoutMs));
        // 可选鉴权 header：将 "Name: Value" 原样注入每个 MCP 请求
        if (def.authHeader() != null && !def.authHeader().isBlank()
                && def.authValue() != null && !def.authValue().isBlank()) {
            String headerName = def.authHeader().trim();
            String headerValue = def.authValue().trim();
            transportBuilder = transportBuilder.addHttpRequestCustomizer(
                    (requestBuilder, method, uri, body, ctx) ->
                            requestBuilder.header(headerName, headerValue));
        }
        McpSyncClient client = McpClient.sync(transportBuilder.build())
                .clientInfo(new McpSchema.Implementation("ai-rag-mcp-client", "0.1.0"))
                .requestTimeout(Duration.ofMillis(def.timeoutMs()))
                .build();
        client.initialize();
        return client;
    }

    private void closeAllClients() {
        for (McpSyncClient client : clients.values()) {
            try {
                client.close();
            } catch (Exception e) {
                LOGGER.debug("【外部MCP】关闭 client 时异常 | msg={}", e.getMessage());
            }
        }
        clients.clear();
    }

    /** Spring 容器关闭时释放连接。 */
    public void shutdown() {
        closeAllClients();
    }

    /** 仅测试单台 server 连通性（管理页"测试连接"，不污染缓存）。 */
    public Map<String, Object> testConnection(ServerDefinition def) {
        Map<String, Object> result = new LinkedHashMap<>();
        try (McpSyncClient client = connect(def)) {
            int tools = client.listTools().tools().size();
            result.put("status", "connected");
            result.put("tools", tools);
        } catch (Exception e) {
            result.put("status", "failed");
            result.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return result;
    }

    /** 供日志诊断：已连接 server 的 endpoint（不含密钥）。 */
    public List<String> connectedEndpoints() {
        List<String> out = new ArrayList<>();
        for (String serverId : clients.keySet()) {
            ServerDefinition def = serverService.definitionById(serverId);
            if (def != null) {
                out.add(def.name() + " -> " + safeEndpoint(def.url()));
            }
        }
        return out;
    }

    private static String safeEndpoint(String url) {
        if (url == null) {
            return "";
        }
        try {
            URI uri = URI.create(url);
            return uri.getScheme() + "://" + uri.getAuthority() + uri.getPath();
        } catch (Exception e) {
            return "(invalid url)";
        }
    }
}
