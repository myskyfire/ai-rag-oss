package com.airag.common.audit;

import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.enums.AuditOutcome;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 鉴权拒绝（401/403）审计记录器（G1，对标 WeKnora 拒绝事件审计 + 1 分钟去重）。
 *
 * <p>由请求级 {@link AuditLogFilter} 在 finally 中调用：鉴权失败多发生在 Filter/拦截器层，
 * 控制器与 {@code AuditTrailInterceptor.afterCompletion} 未必执行，故在此统一兜底记录
 * denied，覆盖最全。</p>
 *
 * <p>低敏约束：只落 actor/role/路由模板/状态码/IP，绝不落原始 URL、query、正文或凭据；
 * path 字段用归一化模板替代原始 URI。旁路原则：开关默认关闭，写入异步且失败静默降级。</p>
 */
@Component
public class AuditDeniedRecorder {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditDeniedRecorder.class);
    private static final String ACTION_DENIED = "access.denied";
    private static final String RESOURCE_TYPE = "access";

    private final AuditLogRepository auditLogRepository;
    private final AuditDenialDeduplicator deduplicator;
    private final UnifiedIdentityProvider unifiedIdentityProvider;

    @Value("${rag.audit.outcome.enabled:false}")
    private boolean enabled;

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
        1, 2, 60L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1024),
        r -> {
            Thread t = new Thread(r, "audit-denied-persist");
            t.setDaemon(true);
            return t;
        },
        new ThreadPoolExecutor.DiscardOldestPolicy());

    public AuditDeniedRecorder(AuditLogRepository auditLogRepository,
                               AuditDenialDeduplicator deduplicator,
                               UnifiedIdentityProvider unifiedIdentityProvider) {
        this.auditLogRepository = auditLogRepository;
        this.deduplicator = deduplicator;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
    }

    /**
     * 在请求结束时调用；非拒绝状态、开关关闭时立即返回，不改变既有行为。
     *
     * @param status 最终 HTTP 状态码
     */
    public void recordIfDenied(HttpServletRequest request, int status, long latencyMs) {
        if (!enabled || (status != 401 && status != 403)) {
            return;
        }
        try {
            Long actor = PermissionHelper.getCurrentUserId();
            String route = RouteTemplateResolver.resolve(request);
            if (!deduplicator.shouldRecord(actor, ACTION_DENIED, route)) {
                return;
            }

            AuditLogEntity log = new AuditLogEntity();
            log.setTraceId(TraceIdHolder.getOrCreate());
            log.setActorUserId(actor);
            log.setActorRole(PermissionHelper.isPlatformAdmin() ? "super_admin"
                : PermissionHelper.isAdmin() ? "admin"
                : (actor != null ? "user" : null));
            log.setTeamId(PermissionHelper.getCurrentUserTeamId());
            // 跨系统代人拒绝：同样补应用身份，沿用 N6 字段
            if (unifiedIdentityProvider != null) {
                UnifiedIdentity identity = unifiedIdentityProvider.getCurrentIdentity();
                if (identity != null && identity.isCrossSystem()) {
                    log.setSystemId(identity.getExternalSystemId());
                    log.setExternalUserId(identity.getExternalUserId());
                    log.setOnBehalfOf(identity.getInternalUserId());
                }
            }
            log.setAction(ACTION_DENIED);
            log.setResourceType(RESOURCE_TYPE);
            log.setRouteTemplate(route);
            log.setPath(route); // 只落模板，不落原始 URL
            log.setMethod(request.getMethod());
            log.setStatusCode(status);
            log.setOutcome(AuditOutcome.DENIED.getCode());
            log.setSuccess(false); // 由 outcome 派生
            log.setIp(getClientIp(request));
            log.setLatencyMs((int) Math.min(latencyMs, Integer.MAX_VALUE));
            persistAsync(log);
        } catch (Exception e) {
            LOGGER.warn("拒绝事件审计记录失败（已降级忽略）| status={} | err={}", status, e.getMessage());
        }
    }

    private void persistAsync(AuditLogEntity log) {
        try {
            executor.execute(() -> {
                try {
                    auditLogRepository.save(log);
                } catch (Exception e) {
                    LOGGER.warn("拒绝事件审计落库失败（已降级忽略）| err={}", e.getMessage());
                }
            });
        } catch (Exception e) {
            LOGGER.warn("拒绝事件审计提交失败（队列满或已关闭）");
        }
    }

    private static String getClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String xri = request.getHeader("X-Real-IP");
        if (xri != null && !xri.isBlank()) {
            return xri;
        }
        return request.getRemoteAddr();
    }

    /** 仅供单测：开启/关闭开关。 */
    void setEnabledForTest(boolean value) {
        this.enabled = value;
    }
}
