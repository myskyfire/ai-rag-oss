package com.airag.application.mcp.client;

import cn.hutool.core.util.StrUtil;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.ExternalMcpServerEntity;
import com.airag.infrastructure.repository.ExternalMcpServerRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 外部 MCP Server 管理用例：CRUD + 配置版本 + 运行时定义解析（团队级隔离）。
 *
 * <p>所有方法强制传 teamId，服务层不提供跨团队查询入口。鉴权 header 值用
 * {@link ApiKeyResolver} 加密后落库，查询一律不回显明文（只回显是否配置）。</p>
 */
@Service
public class ExternalMcpServerService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalMcpServerService.class);
    private static final int DEFAULT_TIMEOUT_MS = 10000;

    /** 运行时连接定义（密钥已解密，仅内存传递，不序列化到前端）。 */
    public record ServerDefinition(String teamId, String serverId, String name, String url,
                                   String authHeader, String authValue, int timeoutMs) {
    }

    private final ExternalMcpServerRepository repository;
    private final ApiKeyResolver apiKeyResolver;

    public ExternalMcpServerService(ExternalMcpServerRepository repository, ApiKeyResolver apiKeyResolver) {
        this.repository = repository;
        this.apiKeyResolver = apiKeyResolver;
    }

    public List<ExternalMcpServerVO> list(Long teamId) {
        return repository.findAll(teamId).stream()
                .map(e -> ExternalMcpServerVO.from(e, StrUtil.isNotBlank(e.getAuthValueCipher())))
                .collect(Collectors.toList());
    }

    public ExternalMcpServerVO create(Long teamId, Command cmd) {
        validate(cmd, true);
        ExternalMcpServerEntity e = new ExternalMcpServerEntity();
        e.setTeamId(teamId);
        e.setServerId(UUID.randomUUID().toString());
        apply(e, cmd, true);
        repository.insert(e);
        LOGGER.info("【外部MCP】新增 Server | teamId={} | serverId={} | name={} | url={}",
                teamId, e.getServerId(), e.getName(), e.getUrl());
        return ExternalMcpServerVO.from(e, hasAuth(e));
    }

    public ExternalMcpServerVO update(Long teamId, String serverId, Command cmd) {
        ExternalMcpServerEntity e = repository.findByServerId(teamId, serverId);
        if (e == null) {
            throw new IllegalArgumentException("外部 MCP Server 不存在");
        }
        validate(cmd, false);
        apply(e, cmd, false);
        repository.update(e);
        return ExternalMcpServerVO.from(e, hasAuth(e));
    }

    public boolean delete(Long teamId, String serverId) {
        return repository.delete(teamId, serverId) > 0;
    }

    public void updateStatus(Long teamId, String serverId, String status, String error) {
        repository.updateStatus(teamId, serverId, status, error);
    }

    // ── 运行时定义（供 manager 连接） ──

    public List<ServerDefinition> activeDefinitions(Long teamId) {
        List<ServerDefinition> out = new ArrayList<>();
        for (ExternalMcpServerEntity e : repository.findActive(teamId)) {
            out.add(toDefinition(e));
        }
        return out;
    }

    public ServerDefinition definitionById(Long teamId, String serverId) {
        ExternalMcpServerEntity e = repository.findByServerId(teamId, serverId);
        return e == null ? null : toDefinition(e);
    }

    private ServerDefinition toDefinition(ExternalMcpServerEntity e) {
        String authValue = StrUtil.isBlank(e.getAuthValueCipher())
                ? null : apiKeyResolver.resolve(e.getAuthValueCipher());
        int timeout = e.getTimeoutMs() == null ? DEFAULT_TIMEOUT_MS : Math.max(1000, e.getTimeoutMs());
        return new ServerDefinition(String.valueOf(e.getTeamId()), e.getServerId(), e.getName(), e.getUrl(),
                e.getAuthHeader(), authValue, timeout);
    }

    /** 团队配置版本：启用 server 数量 + 更新时间戳之和，仅感知本团队配置变化。 */
    public long configVersion(Long teamId) {
        long version = 0;
        for (ExternalMcpServerEntity e : repository.findActive(teamId)) {
            version += e.getUpdatedAt() == null ? 0 : e.getUpdatedAt().toEpochSecond(java.time.ZoneOffset.UTC);
            version += e.getUrl() == null ? 0 : e.getUrl().length();
        }
        return version;
    }

    /** 连接状态视图（管理页展示，不触发连接）。 */
    public List<Map<String, Object>> statusView(Long teamId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExternalMcpServerEntity e : repository.findAll(teamId)) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("serverId", e.getServerId());
            one.put("name", e.getName());
            one.put("url", e.getUrl());
            one.put("isActive", e.getIsActive());
            one.put("lastStatus", e.getLastStatus());
            one.put("lastError", e.getLastError());
            one.put("lastCheckedAt", e.getLastCheckedAt());
            out.add(one);
        }
        return out;
    }

    // ── 内部 ──

    private void apply(ExternalMcpServerEntity e, Command cmd, boolean create) {
        if (StrUtil.isNotBlank(cmd.getName())) {
            e.setName(cmd.getName().trim());
        }
        if (StrUtil.isNotBlank(cmd.getUrl())) {
            e.setUrl(cmd.getUrl().trim());
        }
        e.setAuthHeader(StrUtil.isBlank(cmd.getAuthHeader()) ? null : cmd.getAuthHeader().trim());
        // 鉴权值留空表示不修改（同 API Key 语义）
        if (StrUtil.isNotBlank(cmd.getAuthValue())) {
            e.setAuthValueCipher(apiKeyResolver.encrypt(cmd.getAuthValue().trim()));
        }
        if (cmd.getIsActive() != null) {
            e.setIsActive(cmd.getIsActive());
        }
        if (cmd.getTimeoutMs() != null) {
            e.setTimeoutMs(Math.max(1000, cmd.getTimeoutMs()));
        }
    }

    private void validate(Command cmd, boolean create) {
        if (create && StrUtil.isBlank(cmd.getUrl())) {
            throw new IllegalArgumentException("url 不能为空");
        }
        if (StrUtil.isNotBlank(cmd.getUrl())
                && !(cmd.getUrl().startsWith("http://") || cmd.getUrl().startsWith("https://"))) {
            throw new IllegalArgumentException("url 必须是 http/https 地址");
        }
    }

    private boolean hasAuth(ExternalMcpServerEntity e) {
        return StrUtil.isNotBlank(e.getAuthValueCipher());
    }

    /** 创建/更新命令。authValue 留空表示不修改已有密钥。 */
    public static class Command {
        private String name;
        private String url;
        private String authHeader;
        private String authValue;
        private Integer isActive;
        private Integer timeoutMs;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getAuthHeader() { return authHeader; }
        public void setAuthHeader(String authHeader) { this.authHeader = authHeader; }
        public String getAuthValue() { return authValue; }
        public void setAuthValue(String authValue) { this.authValue = authValue; }
        public Integer getIsActive() { return isActive; }
        public void setIsActive(Integer isActive) { this.isActive = isActive; }
        public Integer getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }
    }
}
