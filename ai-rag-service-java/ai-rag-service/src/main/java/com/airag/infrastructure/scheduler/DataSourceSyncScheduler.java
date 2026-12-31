package com.airag.infrastructure.scheduler;

import com.airag.application.datasource.DataSourceUseCase;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 外部数据源定时轮询调度器。
 *
 * <p>对标 WeKnora / Onyx 的定时同步形态，但采用「到期扫描」而非「每源注册 cron entry」：
 * 复用现有 {@code @Scheduled} 调度线程与 Redis 基础设施，数据源配置变更无需重挂调度表。</p>
 *
 * <ol>
 *   <li>扫描 {@code sync_mode='schedule' AND status='active' AND refresh_interval_sec > 0} 的数据源。</li>
 *   <li>防重叠：最近一次同步批次仍处于 accepted/processing，或距受理时间不足 refresh_interval_sec，跳过。</li>
 *   <li>多实例去重：Redis {@code SET NX EX} 抢占 {@code rag:ds-sync-claim:<sourceId>}，TTL 取 min(间隔, 1h)。</li>
 *   <li>复用 {@link DataSourceUseCase#triggerSync} 派发增量同步，批次记录与任务链路与手动触发完全一致。</li>
 * </ol>
 *
 * <p>Redis 不可用时降级为仅依赖 DB 运行态检查（fail-open）；派发失败会释放 claim，
 * 下一轮扫描自动重试。总开关默认开启，只对显式配置为 schedule 的数据源生效，存量数据源不受影响。</p>
 */
@Component
public class DataSourceSyncScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataSourceSyncScheduler.class);

    private static final String CLAIM_KEY_PREFIX = "rag:ds-sync-claim:";
    private static final Set<String> IN_FLIGHT_STATUSES = Set.of("accepted", "processing");
    private static final long MAX_CLAIM_TTL_SECONDS = 3600L;

    private final DataSourceRepository dataSourceRepository;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final DataSourceUseCase dataSourceUseCase;
    private final StringRedisTemplate redisTemplate;

    /** 总开关：关闭后不再派发定时同步批次。 */
    @Value("${rag.datasource.scheduled-sync.enabled:true}")
    private boolean enabled;

    /** 单轮最多扫描的数据源条数。 */
    @Value("${rag.datasource.scheduled-sync.batch-size:50}")
    private int batchSize;

    public DataSourceSyncScheduler(DataSourceRepository dataSourceRepository,
                                   SourceSyncRunRepository sourceSyncRunRepository,
                                   DataSourceUseCase dataSourceUseCase,
                                   StringRedisTemplate redisTemplate) {
        this.dataSourceRepository = dataSourceRepository;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.dataSourceUseCase = dataSourceUseCase;
        this.redisTemplate = redisTemplate;
    }

    // ---- 仅测试使用：@Value 字段在无 Spring 上下文的单元测试里需要显式注入 ----
    void setEnabledForTest(boolean enabled) { this.enabled = enabled; }
    void setBatchSizeForTest(int batchSize) { this.batchSize = batchSize; }

    /** 每 30 秒扫描一次到期的定时数据源。 */
    @Scheduled(fixedDelay = 30_000, initialDelay = 15_000)
    public void fireDueSources() {
        if (!enabled) {
            return;
        }
        List<DataSourceEntity> candidates;
        try {
            candidates = dataSourceRepository.findActiveScheduledSources();
        } catch (Exception e) {
            LOGGER.warn("【数据源定时同步】扫描候选数据源失败", e);
            return;
        }
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        int limit = Math.min(candidates.size(), Math.max(1, batchSize));
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < limit; i++) {
            try {
                fireOne(candidates.get(i), now);
            } catch (Exception e) {
                LOGGER.warn("【数据源定时同步】派发同步失败 | sourceId={} | msg={}",
                    candidates.get(i).getId(), e.getMessage());
            }
        }
    }

    private void fireOne(DataSourceEntity source, LocalDateTime now) {
        Long sourceId = source.getId();
        Integer intervalSec = source.getRefreshIntervalSec();
        if (intervalSec == null || intervalSec < DataSourceUseCase.MIN_REFRESH_INTERVAL_SEC
            || intervalSec > DataSourceUseCase.MAX_REFRESH_INTERVAL_SEC) {
            LOGGER.warn("【数据源定时同步】跳过非法刷新间隔 | sourceId={} | intervalSec={}", sourceId, intervalSec);
            return;
        }

        SourceSyncRunEntity latest = sourceSyncRunRepository.findLatestByDataSourceId(sourceId);
        if (latest != null) {
            if (IN_FLIGHT_STATUSES.contains(latest.getStatus())) {
                LOGGER.debug("【数据源定时同步】上一批次尚未结束，跳过 | sourceId={} | runCode={}",
                    sourceId, latest.getRunCode());
                return;
            }
            LocalDateTime acceptedAt = latest.getAcceptedAt();
            if (acceptedAt != null
                && Duration.between(acceptedAt, now).getSeconds() < intervalSec) {
                return;
            }
        }

        String claimKey = CLAIM_KEY_PREFIX + sourceId;
        long ttlSeconds = Math.min(intervalSec, MAX_CLAIM_TTL_SECONDS);
        if (!tryClaim(claimKey, ttlSeconds)) {
            LOGGER.debug("【数据源定时同步】已被其它实例抢占，跳过 | sourceId={}", sourceId);
            return;
        }

        try {
            dataSourceUseCase.triggerSync(sourceId, "incremental", false);
            LOGGER.info("【数据源定时同步】增量同步已受理 | sourceId={} | intervalSec={}", sourceId, intervalSec);
        } catch (Exception e) {
            releaseClaim(claimKey);
            throw e;
        }
    }

    private boolean tryClaim(String claimKey, long ttlSeconds) {
        try {
            return Boolean.TRUE.equals(
                redisTemplate.opsForValue().setIfAbsent(claimKey, "1", Duration.ofSeconds(ttlSeconds)));
        } catch (Exception e) {
            LOGGER.warn("【数据源定时同步】Redis 抢占不可用，降级为仅 DB 防重叠 | key={} | error={}",
                claimKey, e.getClass().getSimpleName());
            return true;
        }
    }

    private void releaseClaim(String claimKey) {
        try {
            redisTemplate.delete(claimKey);
        } catch (Exception e) {
            LOGGER.debug("【数据源定时同步】释放抢占键失败 | key={} | msg={}", claimKey, e.getMessage());
        }
    }
}
