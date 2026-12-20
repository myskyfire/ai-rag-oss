package com.airag.controller;

import com.airag.application.datasource.ApiPushUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.ratelimit.RedisRateLimiter;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.datasource.dto.ApiPushCommand;
import com.airag.domain.datasource.vo.SourceSyncRunVO;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部系统知识推送接口（通用推送协议）。
 *
 * <p>供 CRM/工单等外部业务系统通过 {@code X-API-Key} 头鉴权后，
 * 将结构化知识条目推送到 api_push 类型数据源。
 * 该路径不走用户会话（Sa-Token）与跨系统 Token，由本控制器独立完成
 * API Key 校验与限流，已从 SaTokenConfig / CrossSystemAuthInterceptor 放行清单排除。</p>
 *
 * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §10.3</p>
 */
@RestController
@RequestMapping("/rag/api-push")
public class ApiPushController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiPushController.class);

    private static final String API_KEY_HEADER = "X-API-Key";
    /** 推送接口要求的 API Key scope。 */
    private static final String REQUIRED_SCOPE = "api:push";

    /** 单 Key 限流：每窗口最多 60 次推送。 */
    private static final int RATE_LIMIT_MAX_REQUESTS = 60;
    private static final int RATE_LIMIT_WINDOW_SECONDS = 60;

    private final ApiPushUseCase apiPushUseCase;
    private final ApiKeyRepository apiKeyRepository;
    private final RedisRateLimiter redisRateLimiter;

    public ApiPushController(ApiPushUseCase apiPushUseCase, ApiKeyRepository apiKeyRepository,
                             RedisRateLimiter redisRateLimiter) {
        this.apiPushUseCase = apiPushUseCase;
        this.apiKeyRepository = apiKeyRepository;
        this.redisRateLimiter = redisRateLimiter;
    }

    /**
     * 推送一批知识条目。
     *
     * <p>请求头 {@code X-API-Key} 必填（在 API Key 管理页创建，明文仅展示一次）。
     * 单批最多 50 条，字段按白名单校验。条目身份取 sourceRef 或 docKey；
     * 两者都不传时服务端生成 docKey 并在响应的 items 中回传，业务方保存后可用于后续更新。</p>
     */
    @PostMapping("/{sourceId}/items")
    public ApiResponse<SourceSyncRunVO> pushItems(
            @RequestHeader(value = API_KEY_HEADER, required = false) String apiKey,
            @PathVariable Long sourceId,
            @Valid @RequestBody ApiPushCommand command) {
        ApiKeyEntity keyEntity = authenticate(apiKey);
        checkRateLimit(keyEntity);

        SourceSyncRunVO run = apiPushUseCase.push(sourceId, command);
        return ApiResponse.success(run, TraceIdHolder.getOrCreate());
    }

    private ApiKeyEntity authenticate(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "X-API-Key header is required");
        }
        ApiKeyEntity entity = apiKeyRepository.findByKey(apiKey.trim());
        if (entity == null) {
            LOGGER.warn("【API推送】API Key 校验失败（无效/已撤销/已过期） | prefix={}",
                apiKey.length() > 8 ? apiKey.substring(0, 8) + "..." : "***");
            throw new BizException(ErrorCodes.UNAUTHORIZED, "Invalid, revoked or expired API key");
        }
        // V1.72：受限团队 key 以 capabilities 为准（必须含 ingest）；
        // 存量全权限 key（无 capabilities / full_access）沿用旧 api:push scope 判定。
        boolean restricted = !Boolean.TRUE.equals(entity.getFullAccess())
                && entity.getCapabilities() != null && !entity.getCapabilities().isBlank();
        boolean allowed = restricted
                ? ApiKeyRepository.hasCapability(entity,
                        com.airag.infrastructure.entity.ApiKeyScope.CAP_INGEST)
                : ApiKeyRepository.hasScope(entity, REQUIRED_SCOPE);
        if (!allowed) {
            LOGGER.warn("【API推送】API Key 缺少推送权限 | keyId={} | restricted={} | scopes={} | capabilities={}",
                entity.getId(), restricted, entity.getScopes(), entity.getCapabilities());
            throw new BizException(ErrorCodes.FORBIDDEN,
                "API key lacks required capability: ingest");
        }
        apiKeyRepository.updateLastUsed(apiKey.trim());
        return entity;
    }

    /**
     * 按 API Key 限流；Redis 不可用时 fail-open（与检索接口限流策略一致）。
     */
    private void checkRateLimit(ApiKeyEntity keyEntity) {
        String key = "api-push:key-" + keyEntity.getId();
        Long count = redisRateLimiter.incrementAndGet(key, RATE_LIMIT_MAX_REQUESTS, RATE_LIMIT_WINDOW_SECONDS);
        if (count != null && count > RATE_LIMIT_MAX_REQUESTS) {
            LOGGER.warn("【API推送】触发限流 | keyId={} | count={}", keyEntity.getId(), count);
            throw new BizException(ErrorCodes.TOO_MANY_REQUESTS,
                "API push rate limit exceeded, retry later");
        }
    }
}
