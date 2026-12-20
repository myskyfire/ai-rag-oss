package com.airag.controller;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.StructuredSourceGrantEntity;
import com.airag.infrastructure.repository.StructuredSourceGrantRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 已登记结构化来源发布授权管理接口（管理员专用）。
 *
 * <p>替代原 {@code rag.structured-sources.registrations} 静态配置，授权关系落库后可运行时维护，
 * 无需改配置、无需重启。</p>
 */
@RestController
@RequestMapping("/rag/upstream/grants")
public class StructuredSourceGrantController {

    private final StructuredSourceGrantRepository grantRepository;

    public StructuredSourceGrantController(StructuredSourceGrantRepository grantRepository) {
        this.grantRepository = grantRepository;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        if (!PermissionHelper.isTeamAdmin()) {
            return ApiResponse.fail(ErrorCodes.FORBIDDEN, "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        List<Map<String, Object>> result = grantRepository.listAll().stream().map(this::toView).toList();
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> grant(@RequestBody Map<String, Object> body) {
        if (!PermissionHelper.isTeamAdmin()) {
            return ApiResponse.fail(ErrorCodes.FORBIDDEN, "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        StructuredSourceGrantEntity entity = new StructuredSourceGrantEntity();
        entity.setSystemId(required(body, "systemId"));
        entity.setSourceType(required(body, "sourceType"));
        entity.setKbCode(required(body, "kbCode"));
        entity.setTemplateId(required(body, "templateId"));
        entity.setTemplateVersion(required(body, "templateVersion"));
        entity.setInputFormat(required(body, "inputFormat"));
        entity.setSourceNamespace(required(body, "sourceNamespace"));
        entity.setSourceRefPrefix(string(body, "sourceRefPrefix"));
        entity.setEnabled(Boolean.TRUE.equals(body.get("enabled")));
        grantRepository.insert(entity);
        return ApiResponse.success(toView(entity), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{id}/enabled")
    public ApiResponse<Map<String, Object>> setEnabled(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (!PermissionHelper.isTeamAdmin()) {
            return ApiResponse.fail(ErrorCodes.FORBIDDEN, "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        StructuredSourceGrantEntity entity = grantRepository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Grant not found");
        }
        entity.setEnabled(Boolean.TRUE.equals(body.get("enabled")));
        grantRepository.update(entity);
        return ApiResponse.success(toView(entity), TraceIdHolder.getOrCreate());
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> revoke(@PathVariable Long id) {
        if (!PermissionHelper.isTeamAdmin()) {
            return ApiResponse.fail(ErrorCodes.FORBIDDEN, "仅管理员可操作", TraceIdHolder.getOrCreate());
        }
        grantRepository.delete(id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private String required(Map<String, Object> body, String key) {
        Object value = body.get(key);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, key + " is required");
        }
        return String.valueOf(value).trim();
    }

    private String string(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Map<String, Object> toView(StructuredSourceGrantEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entity.getId());
        view.put("systemId", entity.getSystemId());
        view.put("sourceType", entity.getSourceType());
        view.put("kbCode", entity.getKbCode());
        view.put("templateId", entity.getTemplateId());
        view.put("templateVersion", entity.getTemplateVersion());
        view.put("inputFormat", entity.getInputFormat());
        view.put("sourceNamespace", entity.getSourceNamespace());
        view.put("sourceRefPrefix", entity.getSourceRefPrefix());
        view.put("enabled", Boolean.TRUE.equals(entity.getEnabled()));
        view.put("createdAt", entity.getCreatedAt());
        view.put("updatedAt", entity.getUpdatedAt());
        return view;
    }
}
