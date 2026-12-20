package com.airag.application.webhook;

import cn.hutool.core.util.StrUtil;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.WebhookSubscriptionEntity;
import com.airag.infrastructure.repository.WebhookSubscriptionRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 出站 Webhook 订阅管理用例：CRUD + 事件匹配 + 投递目标解析。
 *
 * <p>配置存 DB（运行期动态配置），签名密钥用 {@link ApiKeyResolver} 加密落库，
 * 查询不回显明文（只回显是否配置）。</p>
 */
@Service
public class WebhookSubscriptionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebhookSubscriptionService.class);
    private static final int DEFAULT_MAX_ATTEMPTS = 3;

    /** 运行时投递目标（密钥已解密，仅内存传递）。teamId 仅用于死信归属标记。 */
    public record DeliveryTarget(String subscriptionId, Long teamId, String url, String secret, int maxAttempts) {
    }

    private final WebhookSubscriptionRepository repository;
    private final ApiKeyResolver apiKeyResolver;

    public WebhookSubscriptionService(WebhookSubscriptionRepository repository, ApiKeyResolver apiKeyResolver) {
        this.repository = repository;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** 管理页列表：teamId == null 平台 admin 看全部，否则按团队过滤。 */
    public List<WebhookSubscriptionVO> list(Long teamId) {
        return repository.findByTeam(teamId).stream()
                .map(e -> WebhookSubscriptionVO.from(e, StrUtil.isNotBlank(e.getSecretCipher())))
                .collect(Collectors.toList());
    }

    public WebhookSubscriptionVO create(Long teamId, Command cmd) {
        validate(cmd, true);
        WebhookSubscriptionEntity e = new WebhookSubscriptionEntity();
        e.setSubscriptionId(UUID.randomUUID().toString());
        e.setTeamId(teamId);
        apply(e, cmd);
        repository.insert(e);
        LOGGER.info("【Webhook】新增订阅 | subscription={} | teamId={} | name={} | url={}",
                e.getSubscriptionId(), teamId, e.getName(), e.getUrl());
        return WebhookSubscriptionVO.from(e, hasSecret(e));
    }

    /** 管理页更新：先按 teamId 校验归属，跨团队返回 notFound。 */
    public WebhookSubscriptionVO update(Long teamId, String subscriptionId, Command cmd) {
        WebhookSubscriptionEntity e = repository.findBySubscriptionIdAndTeam(subscriptionId, teamId);
        if (e == null) {
            throw new IllegalArgumentException("Webhook 订阅不存在或无权访问");
        }
        validate(cmd, false);
        apply(e, cmd);
        repository.update(e);
        return WebhookSubscriptionVO.from(e, hasSecret(e));
    }

    /** 管理页删除：先按 teamId 校验归属。 */
    public boolean delete(Long teamId, String subscriptionId) {
        if (repository.findBySubscriptionIdAndTeam(subscriptionId, teamId) == null) {
            return false;
        }
        return repository.delete(subscriptionId) > 0;
    }

    public void updateStatus(String subscriptionId, String status, String error, boolean delivered) {
        repository.updateStatus(subscriptionId, status, error, delivered);
    }

    /** 按订阅 id 解析单个投递目标（管理页测试投递用，带团队归属校验）。 */
    public DeliveryTarget targetById(Long teamId, String subscriptionId) {
        WebhookSubscriptionEntity e = repository.findBySubscriptionIdAndTeam(subscriptionId, teamId);
        if (e == null) {
            return null;
        }
        String secret = StrUtil.isBlank(e.getSecretCipher())
                ? null : apiKeyResolver.resolve(e.getSecretCipher());
        return new DeliveryTarget(e.getSubscriptionId(), e.getTeamId(), e.getUrl(), secret,
                clampAttempts(e.getMaxAttempts()));
    }

    /** 解析某事件类型匹配的启用订阅；`*` 匹配全部。 */
    public List<DeliveryTarget> targetsFor(String eventType) {
        List<DeliveryTarget> out = new ArrayList<>();
        for (WebhookSubscriptionEntity e : repository.findActive()) {
            if (!matches(e.getEventTypes(), eventType)) {
                continue;
            }
            String secret = StrUtil.isBlank(e.getSecretCipher())
                    ? null : apiKeyResolver.resolve(e.getSecretCipher());
            out.add(new DeliveryTarget(e.getSubscriptionId(), e.getTeamId(), e.getUrl(), secret,
                    clampAttempts(e.getMaxAttempts())));
        }
        return out;
    }

    private boolean matches(String eventTypes, String eventType) {
        if (StrUtil.isBlank(eventTypes)) {
            return false;
        }
        Set<String> set = Arrays.stream(eventTypes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return set.contains("*") || set.contains(eventType);
    }

    private void apply(WebhookSubscriptionEntity e, Command cmd) {
        if (StrUtil.isNotBlank(cmd.getName())) {
            e.setName(cmd.getName().trim());
        }
        if (StrUtil.isNotBlank(cmd.getUrl())) {
            e.setUrl(cmd.getUrl().trim());
        }
        if (cmd.getEventTypes() != null) {
            e.setEventTypes(normalizeEventTypes(cmd.getEventTypes()));
        }
        // 密钥留空表示不修改（同 API Key 语义）
        if (StrUtil.isNotBlank(cmd.getSecret())) {
            e.setSecretCipher(apiKeyResolver.encrypt(cmd.getSecret().trim()));
        } else if (cmd.getClearSecret() != null && cmd.getClearSecret()) {
            e.setSecretCipher(null);
        }
        if (cmd.getIsActive() != null) {
            e.setIsActive(cmd.getIsActive());
        }
        if (cmd.getMaxAttempts() != null) {
            e.setMaxAttempts(clampAttempts(cmd.getMaxAttempts()));
        }
    }

    /** 重试次数统一钳制到 [1,10]；DB 里被绕过写入的异常值在此兜底。 */
    private static int clampAttempts(Integer v) {
        return v == null ? DEFAULT_MAX_ATTEMPTS : Math.max(1, Math.min(v, 10));
    }

    /** 校验事件类型白名单，避免拼错导致永不触发；* 单独允许。 */
    private String normalizeEventTypes(String raw) {
        Set<String> allowed = Set.of(
                WebhookEvent.ITEM_INGESTED, WebhookEvent.ITEM_FAILED,
                WebhookEvent.REVIEW_APPROVED, WebhookEvent.TASK_DEAD_LETTER);
        List<String> normalized = new ArrayList<>();
        for (String s : raw.split(",")) {
            String t = s.trim();
            if (t.isEmpty()) {
                continue;
            }
            if ("*".equals(t)) {
                normalized.clear();
                normalized.add("*");
                break;
            }
            if (!allowed.contains(t)) {
                throw new IllegalArgumentException("不支持的事件类型：" + t
                        + "（可选：" + String.join(",", allowed) + ",*）");
            }
            if (!normalized.contains(t)) {
                normalized.add(t);
            }
        }
        return String.join(",", normalized);
    }

    private void validate(Command cmd, boolean create) {
        if (create) {
            if (StrUtil.isBlank(cmd.getUrl())) {
                throw new IllegalArgumentException("url 不能为空");
            }
            if (StrUtil.isBlank(cmd.getEventTypes())) {
                throw new IllegalArgumentException("eventTypes 不能为空");
            }
        }
        if (StrUtil.isNotBlank(cmd.getUrl())
                && !(cmd.getUrl().startsWith("http://") || cmd.getUrl().startsWith("https://"))) {
            throw new IllegalArgumentException("url 必须是 http/https 地址");
        }
    }

    private boolean hasSecret(WebhookSubscriptionEntity e) {
        return StrUtil.isNotBlank(e.getSecretCipher());
    }

    /** 创建/更新命令。secret 留空表示不修改；clearSecret=true 显式清空。 */
    public static class Command {
        private String name;
        private String url;
        private String eventTypes;
        private String secret;
        private Boolean clearSecret;
        private Integer isActive;
        private Integer maxAttempts;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getEventTypes() { return eventTypes; }
        public void setEventTypes(String eventTypes) { this.eventTypes = eventTypes; }
        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public Boolean getClearSecret() { return clearSecret; }
        public void setClearSecret(Boolean clearSecret) { this.clearSecret = clearSecret; }
        public Integer getIsActive() { return isActive; }
        public void setIsActive(Integer isActive) { this.isActive = isActive; }
        public Integer getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(Integer maxAttempts) { this.maxAttempts = maxAttempts; }
    }
}
