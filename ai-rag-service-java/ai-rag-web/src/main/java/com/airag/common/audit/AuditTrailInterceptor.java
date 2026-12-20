package com.airag.common.audit;

import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.enums.AuditOutcome;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 操作审计拦截器 —— 将管理面写操作落库 {@code kb_audit_log}。
 *
 * <p>与 {@link AuditLogFilter}（请求级 access log）语义分离：本拦截器只记录
 * 会改变系统状态的管理/写操作（创建、更新、删除、授权变更、切片编辑回滚等），
 * 并落到 DB 供资源级审计查询。</p>
 *
 * <p>安全边界（与全局约束一致）：只落 ID/计数/路径/状态等低敏字段，绝不落
 * query 正文、answer 正文、chunk 正文、凭据、Authorization 头或异常栈。</p>
 *
 * <p>旁路原则：落库异步执行、失败静默降级，绝不阻断或回退主链路。</p>
 */
@Component
public class AuditTrailInterceptor implements HandlerInterceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditTrailInterceptor.class);

    private static final String ATTR_START_MS = AuditTrailInterceptor.class.getName() + ".startMs";
    /** request 属性：跨系统代人身份快照（preHandle 抓取，避免 afterCompletion 执行顺序依赖） */
    private static final String ATTR_CROSS_IDENTITY = AuditTrailInterceptor.class.getName() + ".crossIdentity";

    private final AuditLogRepository auditLogRepository;
    private final UnifiedIdentityProvider unifiedIdentityProvider;
    private final ThreadPoolExecutor executor;

    /** G1 审计结果六态开关：默认关闭，关闭时行为与旧版逐条一致（仅写 success） */
    @Value("${rag.audit.outcome.enabled:false}")
    private boolean outcomeEnabled;

    public AuditTrailInterceptor(AuditLogRepository auditLogRepository,
                                 UnifiedIdentityProvider unifiedIdentityProvider) {
        this.auditLogRepository = auditLogRepository;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
        // 固定 2 线程 + 有界队列：写操作 QPS 低，队列满时丢弃最旧，绝不阻塞主链路
        this.executor = new ThreadPoolExecutor(
            1, 2, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2048),
            r -> {
                Thread t = new Thread(r, "audit-trail-persist");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 仅审计写操作；GET/HEAD/OPTIONS 等读操作不落审计（查询日志由 log_query 覆盖）
        String method = request.getMethod();
        if (!isWriteMethod(method)) {
            return true;
        }
        request.setAttribute(ATTR_START_MS, System.currentTimeMillis());
        // 抓取跨系统代人身份快照：此时 CrossSystemAuthInterceptor 已注入 ThreadLocal 身份
        if (unifiedIdentityProvider != null) {
            UnifiedIdentity identity = unifiedIdentityProvider.getCurrentIdentity();
            if (identity != null && identity.isCrossSystem()) {
                request.setAttribute(ATTR_CROSS_IDENTITY, identity);
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        String method = request.getMethod();
        if (!isWriteMethod(method)) {
            return;
        }
        Object startObj = request.getAttribute(ATTR_START_MS);
        long latencyMs = startObj instanceof Long
            ? System.currentTimeMillis() - (Long) startObj
            : 0L;

        AuditLogEntity log = new AuditLogEntity();
        log.setTraceId(TraceIdHolder.getOrCreate());
        log.setActorUserId(PermissionHelper.getCurrentUserId());
        // 平台超管独立标记优先（全量审计可追溯），其次登录 admin，再次普通用户
        log.setActorRole(PermissionHelper.isPlatformAdmin() ? "super_admin"
            : PermissionHelper.isAdmin() ? "admin"
            : (PermissionHelper.getCurrentUserId() != null ? "user" : null));
        log.setTeamId(PermissionHelper.getCurrentUserTeamId());
        // 跨系统代人调用：补应用身份 + 被代人，与 traceId 串起"谁 + 哪个应用 + 代表谁"
        Object crossObj = request.getAttribute(ATTR_CROSS_IDENTITY);
        if (crossObj instanceof UnifiedIdentity cross) {
            log.setSystemId(cross.getExternalSystemId());
            log.setExternalUserId(cross.getExternalUserId());
            log.setOnBehalfOf(cross.getInternalUserId());
        }
        log.setMethod(method);
        log.setPath(request.getRequestURI());
        int status = response.getStatus();
        log.setStatusCode(status);
        // G1：开关开启时写 outcome 六态，success 由 outcome 派生；关闭时保持旧行为（仅 success）
        if (outcomeEnabled) {
            String outcome = deriveOutcome(status, ex);
            log.setOutcome(outcome);
            log.setSuccess(AuditOutcome.isSuccess(outcome));
        } else {
            log.setSuccess(status < 400);
        }
        log.setIp(getClientIp(request));
        log.setLatencyMs((int) Math.min(latencyMs, Integer.MAX_VALUE));

        Classification c = classify(request.getRequestURI(), method);
        log.setAction(c.action);
        log.setResourceType(c.resourceType);
        log.setResourceId(c.resourceId);
        log.setTargetKbId(c.targetKbId);

        persistAsync(log);
    }

    private void persistAsync(AuditLogEntity log) {
        try {
            executor.execute(() -> {
                try {
                    auditLogRepository.save(log);
                } catch (Exception e) {
                    LOGGER.warn("审计日志落库失败（已降级忽略）| action={} | err={}",
                        log.getAction(), e.getMessage());
                }
            });
        } catch (Exception e) {
            LOGGER.warn("审计日志提交失败（队列满或已关闭）| action={}", log.getAction());
        }
    }

    /**
     * 由 HTTP 状态与异常派生 outcome。
     *
     * <p>写操作链路只产生 success/failed/partial 三态；denied 由 Filter 层的
     * {@link AuditDeniedRecorder} 单独记录（鉴权失败多发生在控制器之前）。</p>
     *
     * <ul>
     *   <li>2xx → success</li>
     *   <li>3xx → accepted（写操作极少，语义上视为已受理）</li>
     *   <li>4xx/5xx → failed；有未捕获异常时 2xx 也判 failed（结果与实际不符）</li>
     * </ul>
     */
    private static String deriveOutcome(int status, Exception ex) {
        if (status >= 400) {
            return AuditOutcome.FAILED.getCode();
        }
        if (ex != null) {
            return AuditOutcome.FAILED.getCode();
        }
        if (status >= 300) {
            return AuditOutcome.ACCEPTED.getCode();
        }
        return AuditOutcome.SUCCESS.getCode();
    }

    private static boolean isWriteMethod(String method) {
        return "POST".equals(method) || "PUT".equals(method)
            || "PATCH".equals(method) || "DELETE".equals(method);
    }

    /** 仅供单测：开关注入。 */
    void setOutcomeEnabledForTest(boolean value) {
        this.outcomeEnabled = value;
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

    /**
     * 从 URI + HTTP 方法推导资源类型与归一化动作。只保留可控字段，不解析 query。
     */
    private static Classification classify(String uri, String method) {
        // 去掉 context-path 与 /rag 前缀，得到相对资源路径
        String rel = uri;
        int ragIdx = rel.indexOf("/rag/");
        if (ragIdx >= 0) {
            rel = rel.substring(ragIdx + "/rag/".length());
        }
        String[] segs = rel.split("/");
        String base = segs.length > 0 ? segs[0] : "";
        String verb = verbOf(method);

        // 切片级写操作：/items/{itemId}/chunks/{chunkId}[...]
        if ("items".equals(base) && segs.length >= 4 && "chunks".equals(segs[2])) {
            String chunkId = segs[3];
            String action;
            if (segs.length >= 6 && "rollback".equals(segs[4])) {
                action = "chunk.rollback";
            } else {
                action = "chunk.edit";
            }
            return new Classification("chunk", chunkId, action, null);
        }

        switch (base) {
            case "kbs":
                // /kbs/{kbId} 或 /kbs/{kbId}/...
                Long kbId = segs.length > 1 ? parseLong(segs[1]) : null;
                String resourceType = "kb";
                String action = "kb." + verb;
                String resourceId = kbId != null ? String.valueOf(kbId) : null;
                if (segs.length >= 3 && "members".equals(segs[2])) {
                    resourceType = "kb_member";
                    action = "kb.member_" + ("POST".equals(method) ? "add" : "remove");
                    resourceId = segs.length >= 4 ? segs[3] : null;
                }
                return new Classification(resourceType, resourceId, action, kbId);
            case "items":
                Long itemId = segs.length > 1 ? parseLong(segs[1]) : null;
                return new Classification("item", String.valueOf(itemId), "item." + verb, null);
            case "api-keys":
                return new Classification("api_key",
                    segs.length > 1 ? segs[1] : null,
                    "DELETE".equals(method) ? "api_key.revoke" : "api_key." + verb, null);
            case "models":
                return new Classification("model",
                    segs.length > 1 ? segs[1] : null, "model." + verb, null);
            case "data-sources":
                return new Classification("datasource",
                    segs.length > 1 ? segs[1] : null, "datasource." + verb, null);
            case "feedback":
                return new Classification("feedback",
                    segs.length > 1 ? segs[1] : null, "feedback." + verb, null);
            case "eval":
                return new Classification("eval",
                    segs.length > 1 ? segs[1] : null, "eval." + verb, null);
            case "faq":
                return new Classification("faq",
                    segs.length > 1 ? segs[1] : null, "faq." + verb, null);
            case "upstream":
                return new Classification("upstream",
                    segs.length > 1 ? segs[1] : null, "upstream." + verb, null);
            // 平台试用模型池 / 试用额度：/rag/trial/models[{/id}[/enabled]]、/rag/trial/quota[{/id}]
            case "trial":
                String trialSub = segs.length > 1 ? segs[1] : "";
                if ("models".equals(trialSub)) {
                    String mid = segs.length > 2 && !segs[2].isBlank() ? segs[2] : null;
                    // 启停走 PUT /models/{id}/enabled，语义为 update 而非 create
                    String tVerb = (mid != null && segs.length >= 4 && "enabled".equals(segs[3]))
                        ? "update" : verb;
                    return new Classification("trial_model", mid, "trial." + tVerb, null);
                }
                if ("quota".equals(trialSub)) {
                    String qid = segs.length > 2 && !segs[2].isBlank() ? segs[2] : null;
                    return new Classification("trial_quota", qid, "trial_quota." + verb, null);
                }
                return new Classification("trial", null, "trial." + verb, null);
            default:
                return new Classification(base, null, base + "." + verb, null);
        }
    }

    private static String verbOf(String method) {
        if ("POST".equals(method)) return "create";
        if ("PUT".equals(method) || "PATCH".equals(method)) return "update";
        if ("DELETE".equals(method)) return "delete";
        return method.toLowerCase();
    }

    private static Long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final class Classification {
        final String resourceType;
        final String resourceId;
        final String action;
        final Long targetKbId;

        Classification(String resourceType, String resourceId, String action, Long targetKbId) {
            this.resourceType = resourceType;
            this.resourceId = resourceId;
            this.action = action;
            this.targetKbId = targetKbId;
        }
    }
}
