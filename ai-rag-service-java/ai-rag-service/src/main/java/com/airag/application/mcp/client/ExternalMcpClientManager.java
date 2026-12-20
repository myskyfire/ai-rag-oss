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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 外部 MCP Client 管理器（团队级隔离）。
 *
 * <p>读取 DB 中当前团队启用的外部 MCP Server 配置，经 Streamable HTTP 建立
 * {@link McpSyncClient} 连接，把外部工具转成 Spring AI {@link ToolCallback}，
 * 合并进对应团队 Chatbot Agent 的工具集。</p>
 *
 * <p><b>团队隔离</b>：连接缓存与工具缓存按 teamId 分桶（{@code TeamBucket}），
 * A 团队的连接/工具绝不出现在 B 团队。配置版本按团队计算，A 团队改配置只触发
 * A 团队重连。teamId 为 null（旧 admin 身份）时返回空工具集，不做全量聚合。</p>
 *
 * <p>可靠性：旁路失败不阻断主流程——总开关关闭、连接失败、无配置一律降级为空，
 * 绝不抛异常给 chat。单个 server 失败只降级该 server。</p>
 */
@Component
public class ExternalMcpClientManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalMcpClientManager.class);

    private final ExternalMcpServerService serverService;

    @Value("${rag.mcp.client.enabled:false}")
    private boolean enabled;

    @Value("${rag.mcp.client.connect-timeout-ms:5000}")
    private int connectTimeoutMs;

    /** 按团队分桶的缓存：teamId -> 该团队的连接与工具。 */
    private final Map<Long, TeamBucket> buckets = new ConcurrentHashMap<>();

    public ExternalMcpClientManager(ExternalMcpServerService serverService) {
        this.serverService = serverService;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 返回指定团队当前可用的外部工具集合（供 Chatbot Agent 合并）。
     *
     * <p>开关关闭、teamId 为空、连接失败时返回空列表，绝不抛异常。</p>
     */
    public ToolCallback[] externalToolCallbacks(Long teamId) {
        if (!enabled || teamId == null) {
            return new ToolCallback[0];
        }
        try {
            TeamBucket bucket = buckets.computeIfAbsent(teamId, k -> new TeamBucket());
            bucket.ensureConnected(teamId, serverService, connectTimeoutMs);
            List<ToolCallback> snapshot = bucket.cachedCallbacks;
            return snapshot.toArray(new ToolCallback[0]);
        } catch (Exception e) {
            LOGGER.warn("【外部MCP】获取团队工具失败，降级为空 | teamId={} | msg={}", teamId, e.getMessage());
            return new ToolCallback[0];
        }
    }

    /** 强制刷新指定团队的连接与工具（管理页"重连"触发）。 */
    public Map<String, Object> refresh(Long teamId) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (teamId == null) {
            result.put("enabled", enabled);
            result.put("message", "无法确定当前工作空间团队，未执行重连");
            return result;
        }
        TeamBucket bucket = buckets.computeIfAbsent(teamId, k -> new TeamBucket());
        return bucket.refresh(teamId, serverService, enabled, connectTimeoutMs);
    }

    /** 指定团队的连接状态快照（管理页展示，不触发连接）。 */
    public Map<String, Object> status(Long teamId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        if (teamId == null) {
            result.put("message", "无法确定当前工作空间团队");
            result.put("servers", List.of());
            return result;
        }
        TeamBucket bucket = buckets.get(teamId);
        result.put("connectedClients", bucket == null ? 0 : bucket.clients.size());
        result.put("cachedTools", bucket == null ? 0 : bucket.cachedCallbacks.size());
        result.put("configVersion", serverService.configVersion(teamId));
        result.put("servers", serverService.statusView(teamId));
        return result;
    }

    /** 仅测试单台 server 连通性（管理页"测试连接"，不污染缓存）。 */
    public Map<String, Object> testConnection(ServerDefinition def) {
        Map<String, Object> result = new LinkedHashMap<>();
        try (McpSyncClient client = connect(def, connectTimeoutMs)) {
            int tools = client.listTools().tools().size();
            result.put("status", "connected");
            result.put("tools", tools);
        } catch (Exception e) {
            result.put("status", "failed");
            result.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return result;
    }

    /** 供日志诊断：指定团队已连接 server 的 endpoint（不含密钥）。 */
    public List<String> connectedEndpoints(Long teamId) {
        List<String> out = new ArrayList<>();
        TeamBucket bucket = teamId == null ? null : buckets.get(teamId);
        if (bucket == null) {
            return out;
        }
        for (String serverId : bucket.clients.keySet()) {
            ServerDefinition def = serverService.definitionById(teamId, serverId);
            if (def != null) {
                out.add(def.name() + " -> " + safeEndpoint(def.url()));
            }
        }
        return out;
    }

    /** Spring 容器关闭时释放所有团队的连接。 */
    public void shutdown() {
        for (TeamBucket bucket : buckets.values()) {
            bucket.closeAllClients();
        }
        buckets.clear();
    }

    // ── 内部：单团队缓存桶 ──

    private static final class TeamBucket {
        private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();
        private volatile List<ToolCallback> cachedCallbacks = List.of();
        private volatile long cachedConfigVersion = -1;

        synchronized void ensureConnected(Long teamId, ExternalMcpServerService service, int connectTimeoutMs) {
            long version = service.configVersion(teamId);
            if (cachedConfigVersion == version && !cachedCallbacks.isEmpty()) {
                return;
            }
            if (cachedConfigVersion != version) {
                refresh(teamId, service, true, connectTimeoutMs);
            }
        }

        synchronized Map<String, Object> refresh(Long teamId, ExternalMcpServerService service,
                                                 boolean enabled, int connectTimeoutMs) {
            closeAllClients();
            cachedCallbacks = List.of();
            cachedConfigVersion = -1;
            Map<String, Object> result = new LinkedHashMap<>();
            if (!enabled) {
                result.put("enabled", false);
                result.put("message", "外部 MCP Client 未启用（rag.mcp.client.enabled=false）");
                return result;
            }
            List<ServerDefinition> defs = service.activeDefinitions(teamId);
            int connected = 0;
            List<Map<String, Object>> details = new ArrayList<>();
            for (ServerDefinition def : defs) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("serverId", def.serverId());
                one.put("name", def.name());
                one.put("url", def.url());
                try {
                    McpSyncClient client = connect(def, connectTimeoutMs);
                    clients.put(def.serverId(), client);
                    int toolCount = client.listTools().tools().size();
                    service.updateStatus(teamId, def.serverId(), "connected", null);
                    one.put("status", "connected");
                    one.put("tools", toolCount);
                    connected++;
                    LOGGER.info("【外部MCP】连接成功 | teamId={} | serverId={} | name={} | tools={}",
                            teamId, def.serverId(), def.name(), toolCount);
                } catch (Exception e) {
                    String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    service.updateStatus(teamId, def.serverId(), "failed", msg);
                    one.put("status", "failed");
                    one.put("error", msg);
                    LOGGER.warn("【外部MCP】连接失败（已降级）| teamId={} | serverId={} | msg={}",
                            teamId, def.serverId(), msg);
                }
                details.add(one);
            }
            rebuildCallbacks(teamId, service);
            result.put("enabled", true);
            result.put("teamId", String.valueOf(teamId));
            result.put("configured", defs.size());
            result.put("connected", connected);
            result.put("details", details);
            return result;
        }

        private void rebuildCallbacks(Long teamId, ExternalMcpServerService service) {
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
            cachedConfigVersion = service.configVersion(teamId);
            LOGGER.info("【外部MCP】团队工具聚合完成 | teamId={} | servers={} | tools={}",
                    teamId, clients.size(), aggregated.size());
        }

        void closeAllClients() {
            for (McpSyncClient client : clients.values()) {
                try {
                    client.close();
                } catch (Exception e) {
                    LOGGER.debug("【外部MCP】关闭 client 时异常 | msg={}", e.getMessage());
                }
            }
            clients.clear();
        }
    }

    // ── 连接工厂 ──

    private static McpSyncClient connect(ServerDefinition def, int connectTimeoutMs) {
        HttpClientStreamableHttpTransport.Builder transportBuilder =
                HttpClientStreamableHttpTransport.builder(def.url())
                        .connectTimeout(Duration.ofMillis(connectTimeoutMs));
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
