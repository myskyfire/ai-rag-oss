package com.airag.controller;

import com.airag.application.permission.AclRuleUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 资源级 ACL 规则管理接口。
 *
 * <p>用于配置文档/FAQ/知识库粒度的显式 allow/deny 规则。写入后自动递增全局权限版本，
 * 使所有用户的检索缓存失效。管理权限限定 KB owner 或系统管理员。</p>
 */
@RestController
@RequestMapping("/rag")
public class AclRuleController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AclRuleController.class);

    private final AclRuleUseCase aclRuleUseCase;

    public AclRuleController(AclRuleUseCase aclRuleUseCase) {
        this.aclRuleUseCase = aclRuleUseCase;
    }

    /** 查询某资源的 ACL 规则。 */
    @GetMapping("/acl-rules")
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam("resourceType") String resourceType,
            @RequestParam("resourceId") Long resourceId) {
        return ApiResponse.success(aclRuleUseCase.list(resourceType, resourceId),
                TraceIdHolder.getOrCreate());
    }

    /** 创建一条 ACL 规则。 */
    @PostMapping("/acl-rules")
    public ApiResponse<Map<String, Object>> create(@RequestBody CreateAclRuleRequest request) {
        if (request == null) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST, "请求体不能为空");
        }
        return ApiResponse.success(aclRuleUseCase.create(
                request.getResourceType(), request.getResourceId(),
                request.getSubjectType(), request.getSubjectId(),
                request.getEffectType(), request.getPermissionType()),
                TraceIdHolder.getOrCreate());
    }

    /** 删除一条 ACL 规则。 */
    @DeleteMapping("/acl-rules/{ruleId}")
    public ApiResponse<Void> delete(@PathVariable("ruleId") Long ruleId) {
        aclRuleUseCase.delete(ruleId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 创建规则请求体。 */
    public static class CreateAclRuleRequest {
        private String resourceType;
        private Long resourceId;
        private String subjectType;
        private Long subjectId;
        private String effectType;
        private String permissionType;

        public String getResourceType() { return resourceType; }
        public void setResourceType(String resourceType) { this.resourceType = resourceType; }
        public Long getResourceId() { return resourceId; }
        public void setResourceId(Long resourceId) { this.resourceId = resourceId; }
        public String getSubjectType() { return subjectType; }
        public void setSubjectType(String subjectType) { this.subjectType = subjectType; }
        public Long getSubjectId() { return subjectId; }
        public void setSubjectId(Long subjectId) { this.subjectId = subjectId; }
        public String getEffectType() { return effectType; }
        public void setEffectType(String effectType) { this.effectType = effectType; }
        public String getPermissionType() { return permissionType; }
        public void setPermissionType(String permissionType) { this.permissionType = permissionType; }
    }
}
