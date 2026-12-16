package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * API Key 管理接口（管理员专用）。
 */
@RestController
@RequestMapping("/rag/api-keys")
public class ApiKeyController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiKeyController.class);

    private final ApiKeyRepository apiKeyRepository;

    public ApiKeyController(ApiKeyRepository apiKeyRepository) {
        this.apiKeyRepository = apiKeyRepository;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        if (!PermissionHelper.isAdmin()) {
            return ApiResponse.fail("403", "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        List<Map<String, Object>> result = apiKeyRepository.findAll().stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("name", e.getName());
            m.put("prefix", e.getPrefix());
            m.put("status", e.getStatus());
            m.put("expiresAt", e.getExpiresAt());
            m.put("scopes", e.getScopes());
            m.put("lastUsedAt", e.getLastUsedAt());
            m.put("createdAt", e.getCreatedAt());
            return m;
        }).toList();
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, String> body) {
        if (!PermissionHelper.isAdmin()) {
            return ApiResponse.fail("403", "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        String name = body.getOrDefault("name", "API Key");
        // N7：新建必带过期（默认 90 天），scope 默认 api:push。前端可显式覆盖。
        Integer validityDays = null;
        String daysRaw = body.get("expiresInDays");
        if (daysRaw != null && !daysRaw.isBlank()) {
            try {
                validityDays = Integer.valueOf(daysRaw);
            } catch (NumberFormatException ex) {
                return ApiResponse.fail("400", "expiresInDays 必须是整数", TraceIdHolder.getOrCreate());
            }
        }
        String scopes = body.get("scopes");
        LOGGER.info("【API Key】创建API Key | name={} | expiresInDays={} | scopes={}",
            name, validityDays == null ? ApiKeyRepository.DEFAULT_VALIDITY_DAYS : validityDays, scopes);
        ApiKeyEntity entity = apiKeyRepository.create(
            name, PermissionHelper.getCurrentUserId(), validityDays, scopes);
        Map<String, Object> result = new HashMap<>();
        result.put("id", entity.getId());
        result.put("name", entity.getName());
        result.put("apiKey", entity.getApiKey());
        result.put("prefix", entity.getPrefix());
        result.put("expiresAt", entity.getExpiresAt());
        result.put("scopes", entity.getScopes());
        result.put("hint", "请立即复制保存，关闭后无法再次查看完整密钥；到期后需重新创建");
        LOGGER.info("【API Key】API Key已创建 | keyId={} | prefix={}", entity.getId(), entity.getPrefix());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @DeleteMapping("/{keyId}")
    public ApiResponse<Void> revoke(@PathVariable Long keyId) {
        if (!PermissionHelper.isAdmin()) {
            return ApiResponse.fail("403", "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        LOGGER.info("【API Key】撤销API Key | keyId={}", keyId);
        apiKeyRepository.revoke(keyId);
        LOGGER.info("【API Key】API Key已撤销 | keyId={}", keyId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }
}
