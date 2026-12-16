package com.airag.application.permission;

import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.repository.KbAclRuleRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B10：授权定期复核清单导出。
 *
 * <p>扫描全部 ACL 规则，生成授权清单并标记"长期未复核"（createdAt 距今天数超过阈值，
 * 默认 180 天）。<b>只生成清单，不自动回收</b>——过期授权的人工确认/回收由管理员
 * 走 B6 审批流程或 ACL 管理接口完成，符合边界。</p>
 */
@Component
public class AclReviewExportUseCase {

    private final KbAclRuleRepository aclRuleRepository;

    /** 超过该天数未复核的授权标记为 stale（默认 180 天）。 */
    @Value("${rag.acl.review-stale-days:180}")
    private long staleDays;

    public AclReviewExportUseCase(KbAclRuleRepository aclRuleRepository) {
        this.aclRuleRepository = aclRuleRepository;
    }

    /** 复核清单结果。 */
    public record ReviewReport(long total, long staleCount, LocalDateTime generatedAt,
                               List<Map<String, Object>> items) {
    }

    public ReviewReport export() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime staleBefore = now.minusDays(staleDays);
        List<KbAclRuleEntity> rules = aclRuleRepository.selectAll();
        List<Map<String, Object>> items = new ArrayList<>(rules.size());
        long stale = 0;
        for (KbAclRuleEntity rule : rules) {
            boolean isStale = rule.getCreatedAt() != null && rule.getCreatedAt().isBefore(staleBefore);
            if (isStale) {
                stale++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ruleId", rule.getId());
            row.put("resourceType", rule.getResourceType());
            row.put("resourceId", rule.getResourceId());
            row.put("teamId", rule.getTeamId());
            row.put("subjectType", rule.getSubjectType());
            row.put("subjectId", rule.getSubjectId());
            row.put("effectType", rule.getEffectType());
            row.put("permissionType", rule.getPermissionType());
            row.put("createdAt", rule.getCreatedAt() == null ? null : rule.getCreatedAt().toString());
            row.put("staleReview", isStale);
            items.add(row);
        }
        return new ReviewReport(rules.size(), stale, now, items);
    }
}
