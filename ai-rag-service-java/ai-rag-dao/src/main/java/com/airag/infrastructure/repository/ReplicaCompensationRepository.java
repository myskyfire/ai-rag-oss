package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.ReplicaCompensationEntity;
import com.airag.infrastructure.mapper.ReplicaCompensationMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 索引副本补偿记录数据访问层。
 *
 * <p>用于 Java 定时对账调度器扫描并重放 Neo4j 等副本的删除补偿记录。</p>
 */
@Repository
public class ReplicaCompensationRepository {

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_PROCESSING = "processing";
    private static final String STATUS_RESOLVED = "resolved";
    private static final String STATUS_FAILED = "failed";

    private final ReplicaCompensationMapper mapper;

    public ReplicaCompensationRepository(ReplicaCompensationMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 查询指定副本类型、可重放的补偿记录。
     *
     * <p>只查 pending 状态（失败重试也会重置回 pending），并跳过尚未到重试时间的记录，
     * 保证失败记录进入后续补偿周期而非被永久遗弃。</p>
     *
     * @param replicaType 副本类型（qdrant/opensearch/neo4j）
     * @param limit       最大返回条数
     * @return 可重放的补偿记录列表
     */
    public List<ReplicaCompensationEntity> findPendingByType(String replicaType, int limit) {
        LocalDateTime now = LocalDateTime.now();
        return mapper.selectList(
            new LambdaQueryWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getReplicaType, replicaType)
                .eq(ReplicaCompensationEntity::getStatus, STATUS_PENDING)
                .and(w -> w.isNull(ReplicaCompensationEntity::getNextRetryTime)
                    .or()
                    .le(ReplicaCompensationEntity::getNextRetryTime, now))
                .orderByAsc(ReplicaCompensationEntity::getCreatedAt)
                .last("limit " + limit));
    }

    /**
     * 乐观抢占：将 pending 记录标记为 processing。
     *
     * @param id 记录 ID
     * @return 受影响行数，1 表示抢占成功
     */
    public int markProcessing(Long id) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getId, id)
                .eq(ReplicaCompensationEntity::getStatus, STATUS_PENDING)
                .set(ReplicaCompensationEntity::getStatus, STATUS_PROCESSING));
    }

    /**
     * 回收超时的 processing 记录：进程崩溃导致记录永久卡在 processing 时，
     * 将其重置回 pending 并立即可重放，避免补偿被永久遗弃。
     *
     * <p>以 {@code updated_at} 作为最近一次状态变更时间（表定义为 ON UPDATE CURRENT_TIMESTAMP），
     * 超过 lease 时长的 processing 记录视为已失联，重置后进入下一轮扫描。</p>
     *
     * @param replicaType 副本类型
     * @param staleBefore 判定失联的时间阈值（早于此时间视为失联）
     * @return 受影响行数
     */
    public int reclaimStaleProcessing(String replicaType, LocalDateTime staleBefore) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getReplicaType, replicaType)
                .eq(ReplicaCompensationEntity::getStatus, STATUS_PROCESSING)
                .le(ReplicaCompensationEntity::getUpdatedAt, staleBefore)
                .set(ReplicaCompensationEntity::getStatus, STATUS_PENDING)
                .set(ReplicaCompensationEntity::getNextRetryTime, LocalDateTime.now()));
    }

    /**
     * 标记补偿记录为已解决。
     *
     * @param id 记录 ID
     * @return 受影响行数
     */
    public int markResolved(Long id) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getId, id)
                .set(ReplicaCompensationEntity::getStatus, STATUS_RESOLVED)
                .set(ReplicaCompensationEntity::getResolvedAt, LocalDateTime.now()));
    }

    /**
     * 重放失败但未达重试上限：重置为 pending 并递增重试次数、安排下次重试时间。
     *
     * <p>这样失败记录会进入后续补偿周期，而非被永久遗弃；达到上限后才由
     * {@link #markFailed(Long, String)} 置为最终 failed。</p>
     *
     * @param id            记录 ID
     * @param reason        失败原因（已截断）
     * @param nextRetryTime 下次重试时间
     * @return 受影响行数
     */
    public int markRetryable(Long id, String reason, LocalDateTime nextRetryTime) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getId, id)
                .set(ReplicaCompensationEntity::getStatus, STATUS_PENDING)
                .setSql("retry_count = retry_count + 1")
                .set(ReplicaCompensationEntity::getReason, reason)
                .set(ReplicaCompensationEntity::getNextRetryTime, nextRetryTime));
    }

    /**
     * 标记补偿记录为最终失败并记录原因。
     *
     * @param id     记录 ID
     * @param reason 失败原因（已截断）
     * @return 受影响行数
     */
    public int markFailed(Long id, String reason) {
        return mapper.update(null,
            new LambdaUpdateWrapper<ReplicaCompensationEntity>()
                .eq(ReplicaCompensationEntity::getId, id)
                .set(ReplicaCompensationEntity::getStatus, STATUS_FAILED)
                .set(ReplicaCompensationEntity::getReason, reason));
    }
}
