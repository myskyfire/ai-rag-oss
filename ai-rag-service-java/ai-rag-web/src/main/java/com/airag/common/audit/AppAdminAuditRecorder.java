package com.airag.common.audit;

import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.enums.AuditOutcome;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 接入应用管理操作审计（方案决策 5：应用 / actor / 映射的增删改全量写审计）。
 *
 * <p>管理操作低频，同步落库即可；失败静默降级，不影响主链路。只记录资源 ID / 动作 /
 * 操作者等低敏字段，绝不落 clientSecret 等凭据。</p>
 */
@Component
public class AppAdminAuditRecorder {

    private static final Logger LOGGER = LoggerFactory.getLogger(AppAdminAuditRecorder.class);

    private final AuditLogRepository auditLogRepository;

    public AppAdminAuditRecorder(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    /** 记录一条管理操作审计。resourceType: app / app_actor / app_identity；action: create/update/disable/delete/rotate_secret。 */
    public void record(String resourceType, String action, Object resourceId, Long teamId) {
        try {
            AuditLogEntity log = new AuditLogEntity();
            log.setTraceId(TraceIdHolder.getOrCreate());
            log.setActorUserId(PermissionHelper.getCurrentUserId());
            log.setActorRole(PermissionHelper.isPlatformAdmin() ? "super_admin"
                    : PermissionHelper.isAdmin() ? "admin"
                    : PermissionHelper.getCurrentTeamRole());
            log.setTeamId(teamId != null ? teamId : PermissionHelper.getCurrentUserTeamId());
            log.setAction("app." + action);
            log.setResourceType(resourceType);
            log.setResourceId(resourceId == null ? null : String.valueOf(resourceId));
            // method/path 为 kb_audit_log 的 NOT NULL 列，需显式赋值
            log.setMethod("MANAGE");
            log.setPath("/rag/apps/" + resourceType + "/" + action);
            log.setOutcome(AuditOutcome.SUCCESS.getCode());
            log.setSuccess(true);
            auditLogRepository.save(log);
        } catch (Exception e) {
            LOGGER.warn("接入应用管理审计落库失败（已降级忽略）| resourceType={} | action={} | err={}",
                    resourceType, action, e.getMessage());
        }
    }
}
