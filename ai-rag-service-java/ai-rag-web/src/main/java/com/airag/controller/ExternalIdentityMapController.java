package com.airag.controller;

import com.airag.application.datasource.ExternalIdentityMapUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部身份映射核对接口（P3，管理员）。
 *
 * <p>让管理员把源端用户/组映射到平台身份；未映射项检索时 fail-closed。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@RestController
@RequestMapping("/rag/identity-mappings")
public class ExternalIdentityMapController {

    private final ExternalIdentityMapUseCase useCase;

    public ExternalIdentityMapController(ExternalIdentityMapUseCase useCase) {
        this.useCase = useCase;
    }

    /** 映射列表：可按 sourceType / onlyUnmapped 过滤。登录用户可读（便于排查权限）。 */
    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(value = "sourceType", required = false) String sourceType,
            @RequestParam(value = "onlyUnmapped", required = false, defaultValue = "false") boolean onlyUnmapped) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (ExternalIdentityMapEntity e : useCase.list(sourceType, onlyUnmapped)) {
            result.add(toMap(e));
        }
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 新增/修正映射（仅管理员）。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> save(@RequestBody SaveRequest req) {
        requireAdmin();
        ExternalIdentityMapEntity saved = useCase.save(
            req.getSourceType(), req.getIdentityType(), req.getExternalId(),
            req.getPlatformId(), req.getDisplayName(), false);
        return ApiResponse.success(toMap(saved), TraceIdHolder.getOrCreate());
    }

    /** 删除映射（仅管理员）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        requireAdmin();
        useCase.delete(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private static Map<String, Object> toMap(ExternalIdentityMapEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("sourceType", e.getSourceType());
        m.put("identityType", e.getIdentityType());
        m.put("externalId", e.getExternalId());
        m.put("displayName", e.getDisplayName());
        m.put("platformId", e.getPlatformId());
        m.put("mapped", e.getPlatformId() != null);
        m.put("autoMatched", e.getAutoMatched());
        return m;
    }

    private static void requireAdmin() {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可维护身份映射");
        }
    }

    public static class SaveRequest {
        private String sourceType;
        private String identityType;
        private String externalId;
        private Long platformId;
        private String displayName;

        public String getSourceType() { return sourceType; }
        public void setSourceType(String v) { sourceType = v; }
        public String getIdentityType() { return identityType; }
        public void setIdentityType(String v) { identityType = v; }
        public String getExternalId() { return externalId; }
        public void setExternalId(String v) { externalId = v; }
        public Long getPlatformId() { return platformId; }
        public void setPlatformId(Long v) { platformId = v; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String v) { displayName = v; }
    }
}
