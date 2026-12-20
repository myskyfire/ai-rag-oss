package com.airag.controller;

import com.airag.application.permission.AclChangeApprovalUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AclChangeApprovalEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B6：授权变更审批接口。提交开放给登录用户，审批通过/拒绝仅管理员。
 */
@RestController
@RequestMapping("/rag/acl-approvals")
public class AclChangeApprovalController {

    private final AclChangeApprovalUseCase useCase;

    public AclChangeApprovalController(AclChangeApprovalUseCase useCase) {
        this.useCase = useCase;
    }

    /** 提交授权变更（只登记台账，不生效）。 */
    @PostMapping("/submit")
    public ApiResponse<Map<String, Object>> submit(@RequestBody SubmitRequest req) {
        Long applicant = PermissionHelper.getCurrentUserId();
        AclChangeApprovalEntity entity = useCase.submit(
                req.getAction(), req.getResourceType(), req.getResourceId(),
                req.getSubjectType(), req.getSubjectId(), req.getEffectType(),
                req.getPermissionType(), req.getRuleId(), applicant);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("approvalId", entity.getId());
        data.put("status", entity.getStatus());
        data.put("checksum", entity.getChecksum());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 审批通过（管理员）。 */
    @PostMapping("/{id}/approve")
    public ApiResponse<Map<String, Object>> approve(@PathVariable Long id, @RequestBody ApproveRequest req) {
        requireAdmin();
        return ApiResponse.success(useCase.approve(id, req.getChecksum(), PermissionHelper.getCurrentUserId()),
                TraceIdHolder.getOrCreate());
    }

    /** 审批拒绝（管理员）。 */
    @PostMapping("/{id}/reject")
    public ApiResponse<Void> reject(@PathVariable Long id) {
        requireAdmin();
        useCase.reject(id, PermissionHelper.getCurrentUserId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 待审批列表（管理员）。 */
    @GetMapping("/pending")
    public ApiResponse<List<AclChangeApprovalEntity>> pending() {
        requireAdmin();
        return ApiResponse.success(useCase.listPending(), TraceIdHolder.getOrCreate());
    }

    private static void requireAdmin() {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可审批授权变更");
        }
    }

    public static class SubmitRequest {
        private String action;
        private String resourceType;
        private Long resourceId;
        private String subjectType;
        private Long subjectId;
        private String effectType;
        private String permissionType;
        private Long ruleId;

        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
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
        public Long getRuleId() { return ruleId; }
        public void setRuleId(Long ruleId) { this.ruleId = ruleId; }
    }

    public static class ApproveRequest {
        private String checksum;
        public String getChecksum() { return checksum; }
        public void setChecksum(String checksum) { this.checksum = checksum; }
    }
}
