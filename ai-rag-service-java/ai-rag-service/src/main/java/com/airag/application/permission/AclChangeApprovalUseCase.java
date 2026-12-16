package com.airag.application.permission;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.AclChangeApprovalEntity;
import com.airag.infrastructure.repository.AclChangeApprovalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B6：授权变更审批（知识库共享/ACL 变更走审批台账，审批通过才生效）。
 *
 * <p>提交时只登记变更意图到台账（status=pending），<b>不立即写 ACL</b>；
 * 审批通过后才回调 {@link AclRuleUseCase} 真正创建/删除规则，并 bump ACL 版本。
 * 复用既有审批状态机模式，不新建工作流引擎。checksum 绑定变更意图，
 * 审批时校验，防止提交后被篡改。</p>
 */
@Component
public class AclChangeApprovalUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(AclChangeApprovalUseCase.class);

    private final AclChangeApprovalRepository repository;
    private final AclRuleUseCase aclRuleUseCase;

    public AclChangeApprovalUseCase(AclChangeApprovalRepository repository, AclRuleUseCase aclRuleUseCase) {
        this.repository = repository;
        this.aclRuleUseCase = aclRuleUseCase;
    }

    /** 提交授权变更审批。 */
    public AclChangeApprovalEntity submit(String action, String resourceType, Long resourceId,
                                          String subjectType, Long subjectId,
                                          String effectType, String permissionType,
                                          Long ruleId, Long applicant) {
        if (!"create".equals(action) && !"delete".equals(action)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "action must be create or delete");
        }
        if ("create".equals(action)
                && (resourceType == null || resourceId == null || subjectType == null
                    || subjectId == null || effectType == null || permissionType == null)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "create 变更缺少必填参数");
        }
        if ("delete".equals(action) && ruleId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "delete 变更缺少 ruleId");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", action);
        payload.put("resourceType", resourceType);
        payload.put("resourceId", resourceId);
        payload.put("subjectType", subjectType);
        payload.put("subjectId", subjectId);
        payload.put("effectType", effectType);
        payload.put("permissionType", permissionType);
        payload.put("ruleId", ruleId);
        String payloadJson = JSONUtil.toJsonStr(payload);

        AclChangeApprovalEntity entity = new AclChangeApprovalEntity();
        entity.setAction(action);
        entity.setPayloadJson(payloadJson);
        entity.setChecksum(checksum(payloadJson));
        entity.setStatus("pending");
        entity.setRequestedBy(applicant);
        entity.setCreatedAt(LocalDateTime.now());
        repository.insert(entity);
        LOGGER.info("【授权审批】提交 | id={} | action={} | applicant={}", entity.getId(), action, applicant);
        return entity;
    }

    /** 审批通过：校验 checksum 后真正执行 ACL 变更。 */
    public Map<String, Object> approve(Long approvalId, String checksum, Long approver) {
        AclChangeApprovalEntity entity = requirePending(approvalId);
        if (checksum == null || !checksum.equals(entity.getChecksum())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "checksum 不匹配，审批被拒");
        }
        JSONObject payload = JSONUtil.parseObj(entity.getPayloadJson());
        String action = entity.getAction();
        if ("create".equals(action)) {
            aclRuleUseCase.create(
                    payload.getStr("resourceType"), payload.getLong("resourceId"),
                    payload.getStr("subjectType"), payload.getLong("subjectId"),
                    payload.getStr("effectType"), payload.getStr("permissionType"));
        } else {
            aclRuleUseCase.delete(payload.getLong("ruleId"));
        }
        entity.setStatus("approved");
        entity.setApprovedBy(approver);
        entity.setDecidedAt(LocalDateTime.now());
        repository.update(entity);
        LOGGER.info("【授权审批】通过 | id={} | action={} | approver={}", approvalId, action, approver);
        return Map.of("approvalId", approvalId, "status", "approved", "action", action);
    }

    /** 审批拒绝：不执行 ACL 变更。 */
    public void reject(Long approvalId, Long approver) {
        AclChangeApprovalEntity entity = requirePending(approvalId);
        entity.setStatus("rejected");
        entity.setApprovedBy(approver);
        entity.setDecidedAt(LocalDateTime.now());
        repository.update(entity);
        LOGGER.info("【授权审批】拒绝 | id={} | approver={}", approvalId, approver);
    }

    public List<AclChangeApprovalEntity> listPending() {
        return repository.listByStatus("pending");
    }

    private AclChangeApprovalEntity requirePending(Long id) {
        AclChangeApprovalEntity entity = repository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "审批记录不存在");
        }
        if (!"pending".equals(entity.getStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "审批记录已处理");
        }
        return entity;
    }

    static String checksum(String payloadJson) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(payloadJson.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
