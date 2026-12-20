package com.airag.application.quota;

import com.airag.application.notification.NotificationMessage;
import com.airag.application.notification.NotificationService;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.quota.QuotaService;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamStorageQuotaRequestEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.TeamStorageQuotaRequestRepository;
import com.airag.infrastructure.repository.UserRepository;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 团队存储额度扩容申请（轻量留痕，不是审批工作流）。
 *
 * <p>额度扩充是低频 + 高上下文的成本决策，决策仍交给人（联系中台负责人），
 * 系统只负责让过程可追溯：团队发起申请 → 平台管理员批准/驳回 → 结果留痕。
 * 批准时直接改团队额度（复用付费扩容入口），即时生效；不做多级审批、不做自动扩容、
 * 不进现有审批工作台。</p>
 *
 * <p>通知是旁路：提交通知平台管理员、结果通知申请人，任何通知失败都吞掉不影响主流程。</p>
 */
@Service
public class TeamQuotaRequestUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(TeamQuotaRequestUseCase.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final TeamStorageQuotaRequestRepository requestRepository;
    private final QuotaService quotaService;
    private final QuotaUseCase quotaUseCase;
    private final TeamRepository teamRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public TeamQuotaRequestUseCase(TeamStorageQuotaRequestRepository requestRepository,
                                   QuotaService quotaService,
                                   QuotaUseCase quotaUseCase,
                                   TeamRepository teamRepository,
                                   UserRepository userRepository,
                                   NotificationService notificationService) {
        this.requestRepository = requestRepository;
        this.quotaService = quotaService;
        this.quotaUseCase = quotaUseCase;
        this.teamRepository = teamRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    /**
     * 团队成员提交扩容申请。
     *
     * <p>越权控制：teamId 必须来自当前会话可访问的团队，且不能是个人空间（个人空间不纳入团队额度）。
     * 申请额度必须大于当前额度；同一团队有 PENDING 申请时不允许重复提交。</p>
     *
     * @param body {teamId, requestedBytes, reason}
     */
    public Map<String, Object> submit(Map<String, Object> body) {
        if (body == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "请求体不能为空");
        }
        Long teamId = longOf(body.get("teamId"), null, "teamId");
        if (teamId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "teamId 不能为空");
        }
        if (!PermissionHelper.canAccessTeam(teamId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权为该团队申请扩容");
        }
        TeamEntity team = teamRepository.findById(teamId);
        if (team == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "团队不存在");
        }
        if (team.getTeamCode() != null && team.getTeamCode().startsWith("personal-")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "个人空间不支持额度扩容申请");
        }
        long requestedBytes = longOf(body.get("requestedBytes"), null, "requestedBytes");
        long currentBytes = quotaService.limitOfTeam(teamId);
        if (requestedBytes <= 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "申请额度必须大于 0");
        }
        if (requestedBytes <= currentBytes) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "申请额度需大于当前额度");
        }
        if (requestRepository.hasPending(teamId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "该团队已有待处理的扩容申请，请等待平台管理员处理");
        }

        TeamStorageQuotaRequestEntity entity = new TeamStorageQuotaRequestEntity();
        entity.setTeamId(teamId);
        entity.setRequestedBytes(requestedBytes);
        entity.setCurrentBytes(currentBytes);
        entity.setReason(limitStr(body.get("reason"), 500));
        entity.setStatus(TeamStorageQuotaRequestEntity.STATUS_PENDING);
        Long applicantId = PermissionHelper.getCurrentUserId();
        entity.setApplicantId(applicantId);
        entity.setApplicantName(resolveUserName(applicantId));
        requestRepository.save(entity);
        LOGGER.info("【配额申请】团队提交扩容申请 | id={} | teamId={} | requested={} | current={} | applicant={}",
                entity.getId(), teamId, requestedBytes, currentBytes, applicantId);

        notifyAdmins(entity);
        return describe(entity);
    }

    /**
     * 平台管理员：扩容申请列表。status 为空查全部，否则按状态过滤。
     */
    public Map<String, Object> listRequests(String status) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (TeamStorageQuotaRequestEntity e : requestRepository.list(status)) {
            rows.add(describe(e));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("requests", rows);
        result.put("pendingCount", requestRepository.list(TeamStorageQuotaRequestEntity.STATUS_PENDING).size());
        return result;
    }

    /** 团队成员：查看自己团队的申请历史（teamId 来自会话，非法团队直接拒绝）。 */
    public Map<String, Object> myRequests(Long teamId) {
        if (teamId == null || !PermissionHelper.canAccessTeam(teamId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权查看该团队的申请记录");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (TeamStorageQuotaRequestEntity e : requestRepository.listByTeam(teamId)) {
            rows.add(describe(e));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("requests", rows);
        return result;
    }

    /**
     * 平台管理员批准：直接改团队额度（复用付费扩容入口），即时生效；结果通知申请人。
     */
    public Map<String, Object> approve(Long id, Map<String, Object> body) {
        TeamStorageQuotaRequestEntity entity = requirePending(id);
        Long adminId = body == null ? PermissionHelper.getCurrentUserId() : longOf(body.get("decidedBy"),
                PermissionHelper.getCurrentUserId(), "decidedBy");
        // 批准时以申请额度为准；管理员可在 body 用 grantedBytes 覆盖（可选）
        long grantedBytes = body == null ? entity.getRequestedBytes()
                : longOf(body.get("grantedBytes"), entity.getRequestedBytes(), "grantedBytes");
        if (grantedBytes <= 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "批准额度必须大于 0");
        }

        Map<String, Object> quotaBody = new LinkedHashMap<>();
        quotaBody.put("teamId", entity.getTeamId());
        quotaBody.put("quotaBytes", grantedBytes);
        quotaBody.put("updatedBy", adminId);
        quotaUseCase.updateTeamQuota(quotaBody);

        entity.setStatus(TeamStorageQuotaRequestEntity.STATUS_APPROVED);
        entity.setDecidedBy(adminId);
        entity.setDecisionNote(body == null ? null : limitStr(body.get("decisionNote"), 500));
        entity.setDecidedAt(LocalDateTime.now());
        requestRepository.save(entity);
        LOGGER.info("【配额申请】扩容申请已批准 | id={} | teamId={} | granted={} | admin={}",
                id, entity.getTeamId(), grantedBytes, adminId);

        notifyApplicant(entity, true, grantedBytes);
        return describe(entity);
    }

    /**
     * 平台管理员驳回：记状态与驳回原因，结果通知申请人。不改变额度。
     */
    public Map<String, Object> reject(Long id, Map<String, Object> body) {
        TeamStorageQuotaRequestEntity entity = requirePending(id);
        Long adminId = body == null ? PermissionHelper.getCurrentUserId() : longOf(body.get("decidedBy"),
                PermissionHelper.getCurrentUserId(), "decidedBy");
        entity.setStatus(TeamStorageQuotaRequestEntity.STATUS_REJECTED);
        entity.setDecidedBy(adminId);
        entity.setDecisionNote(body == null ? null : limitStr(body.get("decisionNote"), 500));
        entity.setDecidedAt(LocalDateTime.now());
        requestRepository.save(entity);
        LOGGER.info("【配额申请】扩容申请已驳回 | id={} | teamId={} | admin={}", id, entity.getTeamId(), adminId);

        notifyApplicant(entity, false, null);
        return describe(entity);
    }

    private TeamStorageQuotaRequestEntity requirePending(Long id) {
        TeamStorageQuotaRequestEntity entity = requestRepository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "申请单不存在");
        }
        if (!TeamStorageQuotaRequestEntity.STATUS_PENDING.equals(entity.getStatus())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "申请单已处理，不能重复操作");
        }
        return entity;
    }

    // ==================== 通知（旁路，失败不影响主流程） ====================

    /** 提交通知平台管理员：待办入口在配额管理页，通知只是提醒。 */
    private void notifyAdmins(TeamStorageQuotaRequestEntity entity) {
        try {
            List<Long> admins = userRepository.listPlatformAdminIds();
            if (admins.isEmpty()) {
                return;
            }
            String gb = fmtGb(entity.getRequestedBytes());
            notificationService.send(NotificationMessage.builder()
                    .recipients(admins)
                    .type(NotificationEntity.TYPE_QUOTA_REQUEST_SUBMITTED)
                    .title("待处理扩容申请：" + teamName(entity.getTeamId()) + " 申请 " + gb + " GB")
                    .content("团队「" + teamName(entity.getTeamId()) + "」申请将存储额度扩容至 " + gb
                            + " GB。" + (entity.getReason() == null ? "" : " 原因：" + entity.getReason())
                            + " 请在平台运维面板处理。")
                    .resourceType(NotificationEntity.RESOURCE_QUOTA_REQUEST)
                    .resourceId(entity.getId())
                    .link("/platform/ops")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【配额申请】提交通知失败（已降级）| id={} | msg={}", entity.getId(), e.getMessage());
        }
    }

    /** 结果通知申请人。 */
    private void notifyApplicant(TeamStorageQuotaRequestEntity entity, boolean approved, Long grantedBytes) {
        try {
            if (entity.getApplicantId() == null) {
                return;
            }
            String action = approved ? "已批准" : "已驳回";
            String type = approved
                    ? NotificationEntity.TYPE_QUOTA_REQUEST_APPROVED
                    : NotificationEntity.TYPE_QUOTA_REQUEST_REJECTED;
            String content = "你为团队「" + teamName(entity.getTeamId()) + "」提交存储额度扩容申请"
                    + "（申请至 " + fmtGb(entity.getRequestedBytes()) + " GB）" + action + "。";
            if (approved && grantedBytes != null) {
                content += " 额度已调整为 " + fmtGb(grantedBytes) + " GB，即时生效。";
            }
            if (!approved && entity.getDecisionNote() != null && !entity.getDecisionNote().isBlank()) {
                content += " 审批意见：" + entity.getDecisionNote();
            }
            notificationService.send(NotificationMessage.builder()
                    .recipient(entity.getApplicantId())
                    .type(type)
                    .title("扩容申请" + action + "：" + teamName(entity.getTeamId()))
                    .content(content)
                    .resourceType(NotificationEntity.RESOURCE_QUOTA_REQUEST)
                    .resourceId(entity.getId())
                    .link("/admin/quota")
                    .build());
        } catch (Exception e) {
            LOGGER.warn("【配额申请】结果通知失败（已降级）| id={} | msg={}", entity.getId(), e.getMessage());
        }
    }

    private String resolveUserName(Long userId) {
        if (userId == null) {
            return null;
        }
        try {
            UserEntity u = userRepository.findById(userId);
            if (u == null) {
                return null;
            }
            return u.getDisplayName() != null ? u.getDisplayName() : u.getUserName();
        } catch (Exception e) {
            return null;
        }
    }

    private String teamName(Long teamId) {
        TeamEntity team = teamRepository.findById(teamId);
        return team == null || team.getTeamName() == null ? "团队#" + teamId : team.getTeamName();
    }

    private Map<String, Object> describe(TeamStorageQuotaRequestEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("teamId", e.getTeamId());
        m.put("teamName", teamName(e.getTeamId()));
        m.put("requestedBytes", e.getRequestedBytes());
        m.put("requestedGb", fmtGb(e.getRequestedBytes()));
        m.put("currentBytes", e.getCurrentBytes());
        m.put("currentGb", fmtGb(e.getCurrentBytes()));
        m.put("reason", e.getReason());
        m.put("status", e.getStatus());
        m.put("applicantId", e.getApplicantId());
        m.put("applicantName", e.getApplicantName());
        m.put("decidedBy", e.getDecidedBy());
        m.put("decisionNote", e.getDecisionNote());
        m.put("createdAt", e.getCreatedAt() == null ? null : e.getCreatedAt().format(TS));
        m.put("decidedAt", e.getDecidedAt() == null ? null : e.getDecidedAt().format(TS));
        return m;
    }

    private static String fmtGb(Long bytes) {
        if (bytes == null) {
            return "—";
        }
        double n = bytes / 1073741824.0;
        return String.format("%.1f", n);
    }

    private static String limitStr(Object raw, int max) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw);
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static Long longOf(Object raw, Long def, String field) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return def;
        }
        try {
            return Long.parseLong(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, field + " 必须是整数");
        }
    }
}
