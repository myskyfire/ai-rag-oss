package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.response.PageVO;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.mapper.AuditLogMapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

/**
 * 操作审计日志数据访问层。
 */
@Repository
public class AuditLogRepository {

    private final AuditLogMapper auditLogMapper;

    public AuditLogRepository(AuditLogMapper auditLogMapper) {
        this.auditLogMapper = auditLogMapper;
    }

    /**
     * 异步落一条审计日志（由 Filter 调用，失败不阻断主链路）。
     */
    public void save(AuditLogEntity log) {
        if (log.getCreatedAt() == null) {
            log.setCreatedAt(LocalDateTime.now());
        }
        auditLogMapper.insert(log);
    }

    /**
     * 分页查询审计日志（admin 专用），支持按资源类型/动作/目标 KB/操作者过滤。
     */
    public PageVO<AuditLogEntity> page(String resourceType, String action, Long kbId,
                                       Long actorUserId, int pageNo, int pageSize) {
        return page(resourceType, action, kbId, actorUserId, null, pageNo, pageSize);
    }

    /**
     * 分页查询审计日志，增加 actorRole 过滤（如 super_admin 操作全量审计筛查）。
     */
    public PageVO<AuditLogEntity> page(String resourceType, String action, Long kbId,
                                       Long actorUserId, String actorRole, int pageNo, int pageSize) {
        LambdaQueryWrapper<AuditLogEntity> qw = new LambdaQueryWrapper<>();
        if (resourceType != null && !resourceType.isBlank()) {
            qw.eq(AuditLogEntity::getResourceType, resourceType);
        }
        if (action != null && !action.isBlank()) {
            qw.eq(AuditLogEntity::getAction, action);
        }
        if (kbId != null) {
            qw.eq(AuditLogEntity::getTargetKbId, kbId);
        }
        if (actorUserId != null) {
            qw.eq(AuditLogEntity::getActorUserId, actorUserId);
        }
        if (actorRole != null && !actorRole.isBlank()) {
            qw.eq(AuditLogEntity::getActorRole, actorRole);
        }
        qw.orderByDesc(AuditLogEntity::getCreatedAt);
        Page<AuditLogEntity> p = new Page<>(pageNo, pageSize);
        Page<AuditLogEntity> result = auditLogMapper.selectPage(p, qw);
        return PageVO.of(pageNo, pageSize, result.getTotal(), result.getRecords());
    }
}
