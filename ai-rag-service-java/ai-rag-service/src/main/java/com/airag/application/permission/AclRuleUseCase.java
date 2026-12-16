package com.airag.application.permission;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KbAclRuleRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * ACL 规则管理用例：补齐"规则表可读但无写入口"的断链。
 *
 * <p>负责三件事：</p>
 * <ol>
 *   <li>参数合法性（资源类型、主体类型、效果、主体 ID）；</li>
 *   <li>鉴权：资源必须归属存在的 KB，操作者须是该 KB 的 owner 或管理员；</li>
 *   <li>写入/删除后递增全局 ACL 版本，让所有用户的检索缓存失效。</li>
 * </ol>
 *
 * <p>管理入口限制为 KB owner 或系统管理员——只允许 resource 的合法管理者改规则，
 * 避免"配权限的接口本身可被越权利用"这一更严重的洞。</p>
 */
@Component
public class AclRuleUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(AclRuleUseCase.class);

    private static final Set<String> RESOURCE_TYPES = Set.of("kb", "item", "faq");
    private static final Set<String> SUBJECT_TYPES = Set.of("user", "team");
    private static final Set<String> EFFECT_TYPES = Set.of("allow", "deny");
    private static final Set<String> PERMISSION_TYPES = Set.of("read", "edit", "manage");

    private final KbAclRuleRepository aclRuleRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final FaqRepository faqRepository;
    private final AclVersionService aclVersionService;

    public AclRuleUseCase(KbAclRuleRepository aclRuleRepository,
                          KnowledgeBaseRepository knowledgeBaseRepository,
                          KnowledgeItemRepository knowledgeItemRepository,
                          FaqRepository faqRepository,
                          AclVersionService aclVersionService) {
        this.aclRuleRepository = aclRuleRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.faqRepository = faqRepository;
        this.aclVersionService = aclVersionService;
    }

    /** 创建一条 ACL 规则。 */
    public Map<String, Object> create(String resourceType, Long resourceId,
                                      String subjectType, Long subjectId,
                                      String effectType, String permissionType) {
        validate(resourceType, resourceId, subjectType, subjectId, effectType, permissionType);
        Long kbId = resolveKbId(resourceType, resourceId);
        requireManageable(kbId);

        KbAclRuleEntity entity = new KbAclRuleEntity();
        entity.setResourceType(resourceType);
        entity.setResourceId(resourceId);
        // 冗余归属团队：与资源 KB 保持一致，用于租户隔离与反向查询（存量数据由 V1.48 回填）。
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        entity.setTeamId(kb == null ? null : kb.getTeamId());
        entity.setSubjectType(subjectType);
        entity.setSubjectId(subjectId);
        entity.setEffectType(effectType);
        entity.setPermissionType(permissionType);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        aclRuleRepository.insert(entity);

        aclVersionService.bumpAclGlobal(kbId);
        LOGGER.info("【ACL规则】已创建 | ruleId={} | {}={} | {} {} on {} | kbId={}",
                entity.getId(), resourceType, resourceId, effectType, subjectType, subjectId, kbId);
        return toMap(entity);
    }

    /** 删除一条 ACL 规则。 */
    public void delete(Long ruleId) {
        KbAclRuleEntity entity = aclRuleRepository.selectById(ruleId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "ACL rule not found: " + ruleId);
        }
        Long kbId = resolveKbId(entity.getResourceType(), entity.getResourceId());
        requireManageable(kbId);

        aclRuleRepository.deleteById(ruleId);
        aclVersionService.bumpAclGlobal(kbId);
        LOGGER.info("【ACL规则】已删除 | ruleId={} | {}={} | kbId={}",
                ruleId, entity.getResourceType(), entity.getResourceId(), kbId);
    }

    /** 查询某资源的全部规则（只读，仅需能查看该 KB）。 */
    public List<Map<String, Object>> list(String resourceType, Long resourceId) {
        if (resourceType == null || !RESOURCE_TYPES.contains(resourceType)) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "resourceType must be one of " + RESOURCE_TYPES);
        }
        if (resourceId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "resourceId is required");
        }
        Long kbId = resolveKbId(resourceType, resourceId);
        requireManageable(kbId);

        List<Map<String, Object>> result = new ArrayList<>();
        for (KbAclRuleEntity entity : aclRuleRepository.selectByResource(resourceType, resourceId)) {
            result.add(toMap(entity));
        }
        return result;
    }

    private void validate(String resourceType, Long resourceId, String subjectType,
                          Long subjectId, String effectType, String permissionType) {
        if (resourceType == null || !RESOURCE_TYPES.contains(resourceType)) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "resourceType must be one of " + RESOURCE_TYPES);
        }
        if (resourceId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "resourceId is required");
        }
        if (subjectType == null || !SUBJECT_TYPES.contains(subjectType)) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "subjectType must be one of " + SUBJECT_TYPES);
        }
        if (subjectId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "subjectId is required");
        }
        if (effectType == null || !EFFECT_TYPES.contains(effectType)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "effectType must be allow or deny");
        }
        if (permissionType != null && !PERMISSION_TYPES.contains(permissionType)) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "permissionType must be one of " + PERMISSION_TYPES);
        }
    }

    /** 解析资源归属的 KB（faq/item 需要回查，kb 自身即 ID）。 */
    private Long resolveKbId(String resourceType, Long resourceId) {
        return switch (resourceType) {
            case "kb" -> {
                if (!knowledgeBaseRepository.existsById(resourceId)) {
                    throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge base not found: " + resourceId);
                }
                yield resourceId;
            }
            case "item" -> {
                KnowledgeItemEntity item = knowledgeItemRepository.findById(resourceId);
                if (item == null) {
                    throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge item not found: " + resourceId);
                }
                yield item.getKbId();
            }
            case "faq" -> {
                FaqEntity faq = faqRepository.findById(resourceId);
                if (faq == null) {
                    throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "FAQ not found: " + resourceId);
                }
                yield faq.getKbId();
            }
            default -> throw new BizException(ErrorCodes.BAD_REQUEST, "Unsupported resourceType: " + resourceType);
        };
    }

    /** 管理员放行；否则要求当前用户是该 KB 的 owner。 */
    private void requireManageable(Long kbId) {
        if (PermissionHelper.isAdmin()) {
            return;
        }
        Long currentUserId = PermissionHelper.getCurrentUserId();
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        if (kb == null || currentUserId == null || !currentUserId.equals(kb.getOwnerId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "只有知识库所有者或管理员可管理 ACL 规则");
        }
    }

    private Map<String, Object> toMap(KbAclRuleEntity entity) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", entity.getId());
        m.put("resourceType", entity.getResourceType());
        m.put("resourceId", entity.getResourceId());
        m.put("subjectType", entity.getSubjectType());
        m.put("subjectId", entity.getSubjectId());
        m.put("permissionType", entity.getPermissionType());
        m.put("effectType", entity.getEffectType());
        m.put("createdAt", entity.getCreatedAt() == null ? null : entity.getCreatedAt().toString());
        return m;
    }
}
