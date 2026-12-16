package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.mapper.StructuredSourcePublicationMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 结构化发布的跨实例持久化幂等和图谱恢复访问层。
 *
 * <p>数据库唯一键负责一次发布的所有权竞争；恢复任务采用“先查询候选、再条件更新租约”的
 * 双重约束，避免多个服务实例并发重放同一受控 manifest。</p>
 */
@Repository
public class StructuredSourcePublicationRepository {

    private final StructuredSourcePublicationMapper mapper;

    public StructuredSourcePublicationRepository(StructuredSourcePublicationMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 原子认领发布所有权，并判定重放、处理中或有效请求冲突。
     *
     * <p>{@code insertIfAbsent} 依赖唯一键在多实例间选出唯一新建者。已有记录时，摘要不一致
     * 返回冲突；摘要一致但仍在处理返回处理中；已终态则允许读取保存响应进行重放。</p>
     *
     * @param request 已规范化的幂等范围及请求摘要
     * @return 当前调用应执行的认领结果
     */
    public ClaimResult claim(ClaimRequest request) {
        if (mapper.insertIfAbsent(request.callerSysId(), request.kbId(), request.sourceNamespace(),
                request.sourceRef(), request.idempotencyKey(), request.requestDigest(), request.sourceType(),
                request.templateId(), request.templateVersion(), request.inputFormat(), request.traceId()) == 1) {
            StructuredSourcePublicationEntity created = findByScope(request.callerSysId(), request.kbId(),
                    request.sourceRef(), request.idempotencyKey());
            return new ClaimResult(ClaimStatus.NEW, created);
        }
        StructuredSourcePublicationEntity existing = findByScope(request.callerSysId(), request.kbId(),
                request.sourceRef(), request.idempotencyKey());
        if (existing == null) {
            throw new IllegalStateException("Structured source publication claim disappeared");
        }
        if (!MessageDigest.isEqual(request.requestDigest().getBytes(StandardCharsets.US_ASCII),
                existing.getRequestDigest().getBytes(StandardCharsets.US_ASCII))) {
            return new ClaimResult(ClaimStatus.CONFLICT, existing);
        }
        return new ClaimResult("processing".equals(existing.getPublicationStatus())
                ? ClaimStatus.PROCESSING : ClaimStatus.DUPLICATE, existing);
    }

    public StructuredSourcePublicationEntity findByScope(String callerSysId, Long kbId, String sourceRef,
                                                          String idempotencyKey) {
        return mapper.selectOne(new LambdaQueryWrapper<StructuredSourcePublicationEntity>()
                .eq(StructuredSourcePublicationEntity::getCallerSysId, callerSysId)
                .eq(StructuredSourcePublicationEntity::getKbId, kbId)
                .eq(StructuredSourcePublicationEntity::getSourceRef, sourceRef)
                .eq(StructuredSourcePublicationEntity::getIdempotencyKey, idempotencyKey)
                .last("limit 1"));
    }

    public StructuredSourcePublicationEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public void update(StructuredSourcePublicationEntity entity) {
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(entity);
    }

    /**
     * 查询正文已全部完成且图恢复到期的有限候选集。
     *
     * <p>仅声明关系已同步或曾失败、且锚点尚未完成的发布可进入恢复；部分或失败正文永远不会触发
     * 全来源图替换。查询结果仍须通过 {@link #claimGraphRecoveryLease(Long, LocalDateTime, LocalDateTime)}
     * 再次原子认领。</p>
     *
     * @param dueAt 当前调度时间
     * @param limit 单次最多返回数量
     * @return 待尝试恢复的发布记录
     */
    public List<StructuredSourcePublicationEntity> findGraphRecoveryCandidates(LocalDateTime dueAt, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<StructuredSourcePublicationEntity>()
                .eq(StructuredSourcePublicationEntity::getBodyStatus, "completed")
                .in(StructuredSourcePublicationEntity::getRelationshipStatus, List.of("synced", "failed"))
                .in(StructuredSourcePublicationEntity::getAnchorStatus, List.of("pending", "partial", "failed"))
                .lt(StructuredSourcePublicationEntity::getGraphRetryCount, 3)
                .and(wrapper -> wrapper.isNull(StructuredSourcePublicationEntity::getGraphNextRetryAt)
                        .or().le(StructuredSourcePublicationEntity::getGraphNextRetryAt, dueAt))
                .and(wrapper -> wrapper.isNull(StructuredSourcePublicationEntity::getGraphLeaseUntil)
                        .or().lt(StructuredSourcePublicationEntity::getGraphLeaseUntil, dueAt))
                .orderByAsc(StructuredSourcePublicationEntity::getGraphNextRetryAt)
                .last("limit " + Math.max(1, limit)));
    }

    /**
     * 条件更新图恢复租约，确保候选记录只由一个实例执行本轮远程图操作。
     *
     * @param publicationId 发布记录 ID
     * @param now 当前时间，用于判断旧租约是否过期
     * @param leaseUntil 本实例持有租约的截止时间
     * @return {@code true} 表示本实例成功认领，{@code false} 表示已被其他实例处理或状态已变化
     */
    public boolean claimGraphRecoveryLease(Long publicationId, LocalDateTime now, LocalDateTime leaseUntil) {
        StructuredSourcePublicationEntity candidate = new StructuredSourcePublicationEntity();
        candidate.setGraphLeaseUntil(leaseUntil);
        candidate.setUpdatedAt(now);
        return mapper.update(candidate, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<StructuredSourcePublicationEntity>()
                .eq(StructuredSourcePublicationEntity::getId, publicationId)
                .eq(StructuredSourcePublicationEntity::getBodyStatus, "completed")
                .in(StructuredSourcePublicationEntity::getRelationshipStatus, List.of("synced", "failed"))
                .in(StructuredSourcePublicationEntity::getAnchorStatus, List.of("pending", "partial", "failed"))
                .lt(StructuredSourcePublicationEntity::getGraphRetryCount, 3)
                .and(wrapper -> wrapper.isNull(StructuredSourcePublicationEntity::getGraphLeaseUntil)
                        .or().lt(StructuredSourcePublicationEntity::getGraphLeaseUntil, now))) == 1;
    }

    public record ClaimRequest(String callerSysId, Long kbId, String sourceNamespace, String sourceRef,
                               String idempotencyKey, String requestDigest, String sourceType, String templateId,
                               String templateVersion, String inputFormat, String traceId) { }

    public record ClaimResult(ClaimStatus status, StructuredSourcePublicationEntity publication) { }

    public enum ClaimStatus {
        NEW,
        DUPLICATE,
        CONFLICT,
        PROCESSING
    }
}
