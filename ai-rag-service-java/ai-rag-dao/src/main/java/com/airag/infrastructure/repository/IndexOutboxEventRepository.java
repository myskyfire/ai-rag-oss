package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.domain.enums.DispatchStatus;
import com.airag.infrastructure.entity.IndexOutboxEventEntity;
import com.airag.infrastructure.mapper.IndexOutboxEventMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

/**
 * Outbox 事件仓储 — 在写任务表的同一个事务里写入事件，保证事件不丢。
 */
@Repository
public class IndexOutboxEventRepository {

    private static final Logger LOGGER = LoggerFactory.getLogger(IndexOutboxEventRepository.class);

    private final IndexOutboxEventMapper mapper;

    @Value("${rag.retry.base-minutes:2}")
    private double retryBaseMinutes;
    @Value("${rag.retry.multiplier:2}")
    private double retryMultiplier;
    @Value("${rag.retry.max-minutes:30}")
    private long retryMaxMinutes;

    public IndexOutboxEventRepository(IndexOutboxEventMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 同事务插入一条 Outbox 事件。eventCode 自动生成。
     *
     * @param eventType    事件类型
     * @param aggregateId  聚合根 ID（item_id）
     * @param payloadJson  事件负载 JSON
     * @param taskCode     关联任务编码（可选）
     */
    public void insertEvent(String eventType, Long aggregateId, String payloadJson, String taskCode) {
        IndexOutboxEventEntity entity = new IndexOutboxEventEntity();
        entity.setEventCode("EVT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase());
        entity.setEventType(eventType);
        entity.setAggregateType("item");
        entity.setAggregateId(aggregateId);
        entity.setPayload(payloadJson);
        entity.setDispatchStatus(DispatchStatus.PENDING);
        entity.setRetryCount(0);
        entity.setMaxRetryCount(5);
        if (taskCode != null) {
            entity.setPayload(entity.getPayload());
        }
        mapper.insert(entity);
        LOGGER.debug("Outbox event inserted: eventCode={}, eventType={}, aggregateId={}",
            entity.getEventCode(), eventType, aggregateId);
    }

    /**
     * 查询待分发的 Outbox 事件，按创建时间升序，每次最多 limit 条。
     */
    public List<IndexOutboxEventEntity> findPendingEvents(int limit) {
        return mapper.selectList(
            new LambdaQueryWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.PENDING)
                .orderByAsc(IndexOutboxEventEntity::getCreatedAt)
                .last("limit " + limit)
        );
    }

    /**
     * 查询超过 maxRetryCount 的失败事件，用于告警。
     */
    public List<IndexOutboxEventEntity> findExhaustedEvents() {
        return mapper.selectList(
            new LambdaQueryWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.FAILED)
                .apply("retry_count >= max_retry_count")
                .last("limit 100")
        );
    }

    /**
     * 标记事件为 dispatched（已发送给 Python Worker）。
     */
    public int markDispatched(Long eventId) {
        return mapper.update(null,
            new LambdaUpdateWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getId, eventId)
                .set(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.DISPATCHED)
                .setSql("retry_count = retry_count + 1")
        );
    }

    /**
     * 标记事件为 completed（Python 处理完成）。
     */
    public void markCompleted(Long eventId) {
        mapper.update(null,
            new LambdaUpdateWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getId, eventId)
                .set(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.COMPLETED)
        );
    }

    /**
     * 标记事件为 failed 并记录错误信息，设置下次重试时间。
     *
     * @param eventId      事件 ID
     * @param errorMessage 错误信息
     */
    /**
     * 标记失败并按指数退避安排下次重试。
     *
     * <p>退避公式：base * multiplier^currentRetry，封顶 cap。默认 2/4/8/16 分钟、封顶 30 分钟，
     * 可用 rag.retry.base-minutes / rag.retry.multiplier / rag.retry.max-minutes 覆盖。
     * 相比原固定 2 分钟，避免对限流中的 LLM/向量库无效轮询（见元数据方案 §3.3）。</p>
     */
    public void markFailed(Long eventId, String errorMessage) {
        IndexOutboxEventEntity event = mapper.selectById(eventId);
        int currentRetry = event != null && event.getRetryCount() != null ? event.getRetryCount() : 0;
        long delayMinutes = computeRetryDelayMinutes(currentRetry, retryBaseMinutes, retryMultiplier, retryMaxMinutes);
        mapper.update(null,
            new LambdaUpdateWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getId, eventId)
                .set(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.FAILED)
                .set(IndexOutboxEventEntity::getErrorMessage, errorMessage)
                .set(IndexOutboxEventEntity::getNextRetryTime, LocalDateTime.now().plusMinutes(delayMinutes))
                .setSql("retry_count = retry_count + 1")
        );
    }

    /** 指数退避：base * multiplier^retry，封顶 max（静态便于单测）。 */
    static long computeRetryDelayMinutes(int retryCount, double base, double multiplier, long cap) {
        double delay = base * Math.pow(multiplier, Math.max(retryCount, 0));
        return Math.min((long) Math.ceil(delay), cap);
    }

    /**
     * 查询可重试的事件
     */
    public List<IndexOutboxEventEntity> findRetryableEvents(int limit) {
        return mapper.selectList(
            new LambdaQueryWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.FAILED)
                .apply("retry_count < max_retry_count")
                .le(IndexOutboxEventEntity::getNextRetryTime, LocalDateTime.now())
                .last("limit " + limit)
        );
    }

    /**
     * 重置失败事件为 pending 以便重试。
     */
    public void resetToRetry(Long eventId) {
        mapper.update(null,
            new LambdaUpdateWrapper<IndexOutboxEventEntity>()
                .eq(IndexOutboxEventEntity::getId, eventId)
                .set(IndexOutboxEventEntity::getDispatchStatus, DispatchStatus.PENDING)
                .set(IndexOutboxEventEntity::getNextRetryTime, null)
                .set(IndexOutboxEventEntity::getErrorMessage, null)
        );
    }
}
