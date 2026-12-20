package com.airag.controller;

import com.airag.application.audit.AuditLogExportUseCase;
import com.airag.application.audit.AuditLogExportUseCase.ExportResult;
import com.airag.common.audit.AuditLogEnricher;
import com.airag.common.audit.AuditLogVO;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 操作审计日志查询接口（管理员专用）。
 *
 * <p>只暴露低敏字段（ID/动作/资源/操作者/时间/状态），不返回正文或凭据。</p>
 */
@RestController
@RequestMapping("/rag/audit-logs")
public class AuditLogController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogController.class);

    private final AuditLogRepository auditLogRepository;
    private final AuditLogExportUseCase auditLogExportUseCase;
    private final AuditLogEnricher auditLogEnricher;

    public AuditLogController(AuditLogRepository auditLogRepository,
                              AuditLogExportUseCase auditLogExportUseCase,
                              AuditLogEnricher auditLogEnricher) {
        this.auditLogRepository = auditLogRepository;
        this.auditLogExportUseCase = auditLogExportUseCase;
        this.auditLogEnricher = auditLogEnricher;
    }

    /** Entity 分页 → 富化后的 VO 分页（机器字段保留，附加中文语义字段）。 */
    private PageVO<AuditLogVO> toVO(PageVO<AuditLogEntity> page) {
        return PageVO.of(page.getPageNo(), page.getPageSize(), page.getTotal(),
                auditLogEnricher.enrich(page.getList()));
    }

    /**
     * 分页查询审计日志。
     *
     * @param resourceType 资源类型（可选）
     * @param action       动作（可选）
     * @param kbId         目标知识库 ID（可选）
     * @param actorUserId  操作者用户 ID（可选）
     * @param actorRole    操作者角色（可选，如 super_admin 用于超管全量审计筛查）
     * @param pageNo       页码，默认 1
     * @param pageSize     每页条数，默认 20
     */
    @GetMapping
    public ApiResponse<PageVO<AuditLogVO>> list(
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) Long actorUserId,
            @RequestParam(required = false) String actorRole,
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可查看审计日志");
        }
        LOGGER.info("【审计】查询审计日志 | resourceType={} | action={} | kbId={} | actorUserId={} | actorRole={} | pageNo={} | pageSize={}",
                resourceType, action, kbId, actorUserId, actorRole, pageNo, pageSize);
        PageVO<AuditLogEntity> page = auditLogRepository.page(
                resourceType, action, kbId, actorUserId, actorRole, pageNo, pageSize);
        return ApiResponse.success(toVO(page), TraceIdHolder.getOrCreate());
    }

    /**
     * 平台超管操作审计：仅平台超管可查，返回 actorRole=super_admin 的全量操作记录。
     * 独立于团队角色与任何团队开关，供事后追溯"超管跨团队做了什么"。
     */
    @GetMapping("/platform-admin")
    public ApiResponse<PageVO<AuditLogVO>> platformAdminActions(
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        if (!PermissionHelper.isPlatformAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅平台超级管理员可查看超管操作审计");
        }
        LOGGER.info("【审计】查询平台超管操作审计 | actor={}", PermissionHelper.getCurrentUserId());
        PageVO<AuditLogEntity> page = auditLogRepository.page(
                null, null, null, null, "super_admin", pageNo, pageSize);
        return ApiResponse.success(toVO(page), TraceIdHolder.getOrCreate());
    }

    /**
     * 审计日志合规导出：GET /rag/audit-logs/export。
     *
     * <p>过滤条件与分页查询一致，另支持时间窗 from/to（yyyy-MM-dd 或 yyyy-MM-ddTHH:mm:ss）。
     * 仅管理员可导出，返回文件下载（Content-Disposition attachment），条数受硬上限保护。</p>
     */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) Long actorUserId,
            @RequestParam(required = false) String actorRole,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false, defaultValue = "csv") String format) {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可导出审计日志");
        }
        LOGGER.info("【审计】导出审计日志 | resourceType={} | action={} | kbId={} | from={} | to={} | format={}",
                resourceType, action, kbId, from, to, format);
        ExportResult result = auditLogExportUseCase.export(
                resourceType, action, kbId, actorUserId, actorRole, from, to, format);
        byte[] body = result.content().getBytes(StandardCharsets.UTF_8);
        String mime = result.mimeType().startsWith("text/csv")
                ? "text/csv;charset=UTF-8" : "application/json;charset=UTF-8";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + result.fileName() + "\"")
                .contentType(MediaType.parseMediaType(mime))
                .body(body);
    }
}
