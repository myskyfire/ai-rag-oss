package com.airag.application.chatbot.websearch;

import cn.hutool.core.util.StrUtil;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.WebSearchProviderEntity;
import com.airag.infrastructure.repository.WebSearchProviderRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 联网搜索 Provider 管理的业务用例：CRUD + 设默认 + 密钥加密。 */
@Service
public class WebSearchProviderService {

    private static final Logger log = LoggerFactory.getLogger(WebSearchProviderService.class);

    private final WebSearchProviderRepository repository;
    private final WebSearchProviderRegistry registry;
    private final ApiKeyResolver apiKeyResolver;
    private final WebSearchFacade facade;

    public WebSearchProviderService(WebSearchProviderRepository repository,
                                    WebSearchProviderRegistry registry,
                                    ApiKeyResolver apiKeyResolver,
                                    WebSearchFacade facade) {
        this.repository = repository;
        this.registry = registry;
        this.apiKeyResolver = apiKeyResolver;
        this.facade = facade;
    }

    /** 创建/更新命令。apiKey 留空表示不修改已有密钥。 */
    public static class Command {
        private String name;
        private String providerType;
        private String apiKey;
        private String baseUrl;
        private String engineId;
        private Integer maxResults;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getProviderType() { return providerType; }
        public void setProviderType(String providerType) { this.providerType = providerType; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getEngineId() { return engineId; }
        public void setEngineId(String engineId) { this.engineId = engineId; }
        public Integer getMaxResults() { return maxResults; }
        public void setMaxResults(Integer maxResults) { this.maxResults = maxResults; }
    }

    public List<WebSearchProviderVO> list(String userId) {
        return repository.findByUserId(userId).stream()
            .map(e -> WebSearchProviderVO.from(e, hasKey(e)))
            .collect(Collectors.toList());
    }

    /** 新增实例；第一个实例自动设为默认。 */
    public WebSearchProviderVO create(String userId, Command cmd) {
        validate(cmd, true);
        boolean isFirst = repository.findDefault(userId) == null;
        WebSearchProviderEntity e = new WebSearchProviderEntity();
        e.setProviderId(UUID.randomUUID().toString());
        e.setUserId(userId);
        applyCommand(e, cmd, true);
        e.setIsDefault(isFirst ? 1 : 0);
        e.setIsActive(1);
        repository.insert(e);
        log.info("【联网搜索】新增 Provider | userId={} providerId={} type={}",
            userId, e.getProviderId(), e.getProviderType());
        return WebSearchProviderVO.from(e, hasKey(e));
    }

    /** 更新实例；apiKey 留空保留原密文。 */
    public WebSearchProviderVO update(String userId, String providerId, Command cmd) {
        WebSearchProviderEntity e = repository.findByProviderId(userId, providerId);
        if (e == null) {
            throw new IllegalArgumentException("Provider 不存在");
        }
        validate(cmd, false);
        applyCommand(e, cmd, false);
        repository.update(e);
        return WebSearchProviderVO.from(e, hasKey(e));
    }

    public boolean delete(String userId, String providerId) {
        return repository.delete(userId, providerId) > 0;
    }

    /** 设为默认：先清标记再设置（非事务，但并发风险低；单用户配置场景可接受）。 */
    public void setDefault(String userId, String providerId) {
        WebSearchProviderEntity e = repository.findByProviderId(userId, providerId);
        if (e == null) {
            throw new IllegalArgumentException("Provider 不存在");
        }
        repository.clearDefault(userId);
        repository.setDefault(userId, providerId);
    }

    public boolean test(String userId, String providerId) {
        return facade.test(userId, providerId);
    }

    public boolean testRaw(Command cmd) {
        return facade.testRaw(cmd.getProviderType(), cmd.getApiKey(), cmd.getBaseUrl(), cmd.getEngineId());
    }

    private void applyCommand(WebSearchProviderEntity e, Command cmd, boolean create) {
        if (StrUtil.isNotBlank(cmd.getName())) {
            e.setName(cmd.getName().trim());
        }
        if (StrUtil.isNotBlank(cmd.getProviderType())) {
            e.setProviderType(cmd.getProviderType().trim().toLowerCase());
        }
        if (StrUtil.isNotBlank(cmd.getApiKey())) {
            e.setApiKeyCipher(apiKeyResolver.encrypt(cmd.getApiKey().trim()));
        }
        e.setBaseUrl(StrUtil.isBlank(cmd.getBaseUrl()) ? null : cmd.getBaseUrl().trim());
        e.setEngineId(StrUtil.isBlank(cmd.getEngineId()) ? null : cmd.getEngineId().trim());
        if (cmd.getMaxResults() != null) {
            e.setMaxResults(Math.max(1, Math.min(cmd.getMaxResults(), 10)));
        }
    }

    private void validate(Command cmd, boolean create) {
        if (create) {
            if (StrUtil.isBlank(cmd.getName())) {
                throw new IllegalArgumentException("name 不能为空");
            }
            if (StrUtil.isBlank(cmd.getProviderType())) {
                throw new IllegalArgumentException("providerType 不能为空");
            }
        }
        if (!create && StrUtil.isBlank(cmd.getName()) && StrUtil.isBlank(cmd.getProviderType())
            && StrUtil.isBlank(cmd.getApiKey()) && StrUtil.isBlank(cmd.getBaseUrl())
            && StrUtil.isBlank(cmd.getEngineId()) && cmd.getMaxResults() == null) {
            throw new IllegalArgumentException("没有需要更新的字段");
        }
        if (StrUtil.isNotBlank(cmd.getProviderType())
            && registry.get(cmd.getProviderType()) == null) {
            throw new IllegalArgumentException("不支持的引擎类型：" + cmd.getProviderType());
        }
        if (StrUtil.isNotBlank(cmd.getBaseUrl())
            && !(cmd.getBaseUrl().startsWith("http://") || cmd.getBaseUrl().startsWith("https://"))) {
            throw new IllegalArgumentException("base_url 必须是 http/https 地址");
        }
    }

    private boolean hasKey(WebSearchProviderEntity e) {
        return StrUtil.isNotBlank(e.getApiKeyCipher());
    }
}
