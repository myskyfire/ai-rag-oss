package com.airag.controller;

import com.airag.application.permission.AclReviewExportUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * B10：授权定期复核清单导出接口（仅管理员）。只生成清单，不自动回收。
 */
@RestController
@RequestMapping("/rag/acl-review")
public class AclReviewController {

    private final AclReviewExportUseCase exportUseCase;

    public AclReviewController(AclReviewExportUseCase exportUseCase) {
        this.exportUseCase = exportUseCase;
    }

    @GetMapping("/export")
    public ApiResponse<AclReviewExportUseCase.ReviewReport> export() {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可导出授权复核清单");
        }
        return ApiResponse.success(exportUseCase.export(), TraceIdHolder.getOrCreate());
    }
}
