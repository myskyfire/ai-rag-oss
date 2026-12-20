package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.response.PageVO;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.mapper.AuditLogMapper;
import java.time.LocalDateTime;
import java.util.List;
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

    /**
     * G10 统一视图：按 traceId 查审计记录（限量，只读低敏字段）。
     */
    public List<AuditLogEntity> findByTraceId(String traceId, int limit) {
        LambdaQueryWrapper<AuditLogEntity> qw = new LambdaQueryWrapper<>();
        qw.eq(AuditLogEntity::getTraceId, traceId)
          .orderByDesc(AuditLogEntity::getCreatedAt)
          .last("LIMIT " + Math.max(1, limit));
        return auditLogMapper.selectList(qw);
    }

    /**
     * 审计导出：按与分页查询一致的过滤条件取全量（限量），供合规导出。
     *
     * <p>只取实体本身的低敏字段（AuditLogEntity 注解已约束不落正文/凭据）；
     * 按 createdAt 倒序，硬上限 maxRows 防一次拖库。时间范围可空。</p>
     */
    public List<AuditLogEntity> findForExport(String resourceType, String action, Long kbId,
                                              Long actorUserId, String actorRole,
                                              LocalDateTime from, LocalDateTime to, int maxRows) {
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
        if (from != null) {
            qw.ge(AuditLogEntity::getCreatedAt, from);
        }
        if (to != null) {
            qw.le(AuditLogEntity::getCreatedAt, to);
        }
        qw.orderByDesc(AuditLogEntity::getCreatedAt);
        qw.last("LIMIT " + Math.max(1, maxRows));
        return auditLogMapper.selectList(qw);
    }

    /**
     * G7 审计保留期：删除 created_at 早于 cutoff 的记录（分批 LIMIT 防长事务）。
     *
     * @return 本批删除条数；0 表示该时间窗已清空或无过期记录
     */
    public int deleteBefore(LocalDateTime cutoff, int batchSize) {
        LambdaQueryWrapper<AuditLogEntity> qw = new LambdaQueryWrapper<>();
        qw.lt(AuditLogEntity::getCreatedAt, cutoff);
        qw.last("LIMIT " + Math.max(1, batchSize));
        return auditLogMapper.delete(qw);
    }
}
