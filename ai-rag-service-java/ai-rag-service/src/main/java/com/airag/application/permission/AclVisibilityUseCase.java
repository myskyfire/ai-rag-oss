package com.airag.application.permission;

import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B9：权限可视化——对象 → 被授权的主体（人/团队）反向查询。
 *
 * <p>在 {@link AclRuleUseCase#list} 返回的 ACL 规则基础上，按 subjectType 富化主体名称，
 * 让前端可直接展示"谁/哪个团队对某库/文档有什么权限"。<b>只展示已有显式 ACL，
 * 不自行推导继承权限</b>（符合边界），避免给出与实际鉴权不一致的误导结果。</p>
 */
@Component
public class AclVisibilityUseCase {

    private final AclRuleUseCase aclRuleUseCase;
    private final UserRepository userRepository;
    private final TeamRepository teamRepository;

    public AclVisibilityUseCase(AclRuleUseCase aclRuleUseCase,
                                UserRepository userRepository,
                                TeamRepository teamRepository) {
        this.aclRuleUseCase = aclRuleUseCase;
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
    }

    /** 查询某资源被授权的主体清单（含名称富化）。 */
    public List<Map<String, Object>> listGrantees(String resourceType, Long resourceId) {
        List<Map<String, Object>> rules = aclRuleUseCase.list(resourceType, resourceId);
        List<Map<String, Object>> result = new ArrayList<>(rules.size());
        for (Map<String, Object> rule : rules) {
            Map<String, Object> view = new LinkedHashMap<>(rule);
            String subjectType = String.valueOf(rule.get("subjectType"));
            Object subjectId = rule.get("subjectId");
            view.put("subjectName", resolveName(subjectType, subjectId));
            result.add(view);
        }
        return result;
    }

    private String resolveName(String subjectType, Object subjectId) {
        if (subjectId == null) {
            return null;
        }
        Long id;
        try {
            id = subjectId instanceof Number n ? n.longValue() : Long.valueOf(String.valueOf(subjectId));
        } catch (NumberFormatException e) {
            return null;
        }
        if ("user".equals(subjectType)) {
            UserEntity user = userRepository.findById(id);
            return user == null ? null : user.getDisplayName();
        }
        if ("team".equals(subjectType)) {
            TeamEntity team = teamRepository.findById(id);
            return team == null ? null : team.getTeamName();
        }
        return null;
    }
}
