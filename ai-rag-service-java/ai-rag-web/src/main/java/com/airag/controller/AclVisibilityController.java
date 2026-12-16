package com.airag.controller;

import com.airag.application.permission.AclVisibilityUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * B9：权限可视化接口——查询"谁能看这个库/文档"。
 *
 * <p>复用 AclRuleUseCase.list 的鉴权（KB owner 或管理员），只展示显式 ACL，
 * 不推导继承权限。</p>
 */
@RestController
@RequestMapping("/rag/acl-visibility")
public class AclVisibilityController {

    private final AclVisibilityUseCase useCase;

    public AclVisibilityController(AclVisibilityUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping("/grantees")
    public ApiResponse<List<Map<String, Object>>> grantees(
            @RequestParam String resourceType,
            @RequestParam Long resourceId) {
        return ApiResponse.success(useCase.listGrantees(resourceType, resourceId),
                TraceIdHolder.getOrCreate());
    }
}
