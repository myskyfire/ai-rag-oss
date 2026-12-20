package com.airag.common.audit;

import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 审计日志富化器：把机器字段（action/resourceType/actorUserId/outcome）翻译成
 * 可直接展示的中文语义，产出 {@link AuditLogVO}。
 *
 * <p>只做展示层映射，不改写原始事实；所有机器字段原样复制到 VO，供详情抽屉与导出使用。
 * 操作者姓名按 ID 惰性查库，内置超管（id=0 或 actorRole=super_admin）不在用户表中，
 * 兜底为"系统超级管理员"。</p>
 */
@Component
public class AuditLogEnricher {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    private final UserRepository userRepository;

    public AuditLogEnricher(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** 批量富化；用一次请求内的共享缓存避免逐条查用户表。 */
    public List<AuditLogVO> enrich(List<AuditLogEntity> entities) {
        Map<Long, String> cache = new HashMap<>();
        java.util.ArrayList<AuditLogVO> out = new java.util.ArrayList<>();
        if (entities != null) {
            for (AuditLogEntity e : entities) {
                if (e != null) out.add(enrichOne(e, cache));
            }
        }
        return out;
    }

    /** 单条富化。 */
    public AuditLogVO enrichOne(AuditLogEntity e) {
        return enrichOne(e, new HashMap<>());
    }

    private AuditLogVO enrichOne(AuditLogEntity e, Map<Long, String> cache) {
        AuditLogVO v = new AuditLogVO();
        // 机器字段原样复制
        v.setId(e.getId());
        v.setTraceId(e.getTraceId());
        v.setCreatedAt(e.getCreatedAt());
        v.setActorUserId(e.getActorUserId());
        v.setActorRole(e.getActorRole());
        v.setTeamId(e.getTeamId());
        v.setSystemId(e.getSystemId());
        v.setExternalUserId(e.getExternalUserId());
        v.setOnBehalfOf(e.getOnBehalfOf());
        v.setAction(e.getAction());
        v.setResourceType(e.getResourceType());
        v.setResourceId(e.getResourceId());
        v.setTargetKbId(e.getTargetKbId());
        v.setMethod(e.getMethod());
        v.setPath(e.getPath());
        v.setRouteTemplate(e.getRouteTemplate());
        v.setStatusCode(e.getStatusCode());
        v.setSuccess(e.getSuccess());
        v.setOutcome(e.getOutcome());
        v.setIp(e.getIp());
        v.setLatencyMs(e.getLatencyMs());

        // 人话字段
        String actor = resolveActor(e, cache);
        String action = actionLabel(e.getAction());
        String resource = resourceLabel(e.getResourceType());
        String outcome = outcomeLabel(e);
        v.setActorDisplay(actor);
        v.setActionLabel(action);
        v.setResourceLabel(resource);
        v.setOutcomeLabel(outcome);

        String time = e.getCreatedAt() == null ? "" : e.getCreatedAt().format(HHMM);
        StringBuilder sb = new StringBuilder(actor);
        if (!time.isBlank()) sb.append(" 于 ").append(time);
        sb.append(" · ").append(action);
        String target = firstNonBlank(e.getResourceId(),
            e.getTargetKbId() == null ? null : "KB " + e.getTargetKbId());
        if (target != null) sb.append("（").append(target).append("）");
        v.setSummary(sb.toString());
        return v;
    }

    /** 操作者显示名：跨系统应用 > 内置超管 > 数据库用户 > 兜底 ID。 */
    private String resolveActor(AuditLogEntity e, Map<Long, String> cache) {
        if (e.getSystemId() != null && !e.getSystemId().isBlank()) {
            String app = e.getSystemId();
            String ext = e.getExternalUserId();
            return "应用 " + app + (ext != null && !ext.isBlank() ? " / " + ext : "");
        }
        Long uid = e.getActorUserId();
        if (uid == null) {
            return e.getActorRole() != null ? roleLabel(e.getActorRole()) : "未知操作者";
        }
        if (uid == 0L || "super_admin".equals(e.getActorRole())) {
            return "系统超级管理员";
        }
        String name = cache.get(uid);
        if (name == null) {
            name = lookupUserName(uid);
            cache.put(uid, name);
        }
        return name;
    }

    private String lookupUserName(Long uid) {
        try {
            UserEntity user = userRepository.findById(uid);
            if (user != null) {
                String display = user.getDisplayName();
                if (display != null && !display.isBlank()) return display;
                if (user.getUserName() != null && !user.getUserName().isBlank()) return user.getUserName();
            }
        } catch (Exception ignored) {
            // 姓名解析失败不阻断审计展示，回退到 ID
        }
        return "用户 " + uid;
    }

    private static String roleLabel(String role) {
        return switch (role) {
            case "super_admin" -> "系统超级管理员";
            case "admin" -> "团队管理员";
            case "owner" -> "团队所有者";
            case "user", "member" -> "团队成员";
            default -> role;
        };
    }

    /** 动作码 → 中文短语。优先精确匹配，未命中时按 resource.verb 组合推导。 */
    static String actionLabel(String action) {
        if (action == null || action.isBlank()) return "操作";
        return switch (action) {
            case "trial.create" -> "创建试用模型";
            case "trial.update" -> "更新试用模型";
            case "trial.delete" -> "删除试用模型";
            case "trial_quota.create", "trial_quota.update" -> "配置试用额度";
            case "trial_quota.delete" -> "删除试用额度";
            case "kb.create" -> "创建知识库";
            case "kb.update" -> "更新知识库";
            case "kb.delete" -> "删除知识库";
            case "kb.member_add" -> "添加知识库成员";
            case "kb.member_remove" -> "移除知识库成员";
            case "item.create" -> "上传文档";
            case "item.update" -> "更新文档";
            case "item.delete" -> "删除文档";
            case "chunk.edit" -> "编辑切片";
            case "chunk.rollback" -> "回滚切片";
            case "model.create" -> "新增模型";
            case "model.update" -> "更新模型";
            case "model.delete" -> "删除模型";
            case "api_key.create" -> "创建 API Key";
            case "api_key.revoke" -> "吊销 API Key";
            case "datasource.create" -> "新增数据源";
            case "datasource.update" -> "更新数据源";
            case "datasource.delete" -> "删除数据源";
            case "faq.create" -> "新增 FAQ";
            case "faq.update" -> "更新 FAQ";
            case "faq.delete" -> "删除 FAQ";
            // 历史版本 default 分支按 URI 首段拼出的动作码，保留兼容
            case "ask.create" -> "发起问答";
            case "search.create" -> "检索查询";
            case "teams.create" -> "新增团队";
            case "team.create" -> "新增团队";
            case "feedback.create" -> "提交反馈";
            default -> composeAction(action);
        };
    }

    /** 兜底：把 kb.update 这类拆成"资源中文 + 动词中文"。 */
    private static String composeAction(String action) {
        int dot = action.indexOf('.');
        String res = dot > 0 ? action.substring(0, dot) : action;
        String verb = dot > 0 ? action.substring(dot + 1) : "";
        String resLabel = resourceLabel(res);
        String verbLabel = switch (verb) {
            case "create" -> "新增";
            case "update" -> "更新";
            case "delete" -> "删除";
            case "revoke" -> "吊销";
            case "enable" -> "启用";
            case "disable" -> "停用";
            case "add" -> "添加";
            case "remove" -> "移除";
            case "edit" -> "编辑";
            default -> verb.isBlank() ? "操作" : verb;
        };
        if (resLabel.isEmpty() || resLabel.equals(res)) return verbLabel;
        return resLabel + verbLabel;
    }

    /** 资源码 → 中文名。与前端筛选下拉保持一致。 */
    static String resourceLabel(String code) {
        if (code == null || code.isBlank()) return "";
        return switch (code) {
            case "kb" -> "知识库";
            case "kb_member" -> "知识库成员";
            case "item" -> "文档";
            case "chunk" -> "切片";
            case "api_key" -> "API Key";
            case "model" -> "模型";
            case "trial", "trial_model" -> "试用模型";
            case "trial_quota" -> "试用额度";
            case "datasource" -> "数据源";
            case "feedback" -> "反馈";
            case "eval" -> "评测";
            case "faq" -> "FAQ";
            case "upstream" -> "结构化来源";
            case "ask" -> "智能问答";
            case "search" -> "检索";
            case "teams", "team" -> "团队";
            default -> code;
        };
    }

    /** outcome 六态 + success 兜底 → 中文结果。 */
    private static String outcomeLabel(AuditLogEntity e) {
        String o = e.getOutcome();
        if (o == null || o.isBlank()) {
            return Boolean.TRUE.equals(e.getSuccess()) ? "成功" : "失败";
        }
        return switch (o) {
            case "success" -> "成功";
            case "accepted" -> "已受理";
            case "denied" -> "被拒绝";
            case "failed" -> "失败";
            case "partial" -> "部分成功";
            case "canceled" -> "已取消";
            default -> o;
        };
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return null;
    }
}
