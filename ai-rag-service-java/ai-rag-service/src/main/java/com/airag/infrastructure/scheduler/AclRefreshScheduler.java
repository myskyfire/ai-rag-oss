package com.airag.infrastructure.scheduler;

import com.airag.application.datasource.ConnectorRegistry;
import com.airag.application.datasource.DataSourceUseCase;
import com.airag.application.datasource.spi.Capability;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.entity.SourceSyncRunEntity;
import com.airag.infrastructure.repository.DataSourceRepository;
import com.airag.infrastructure.repository.SourceSyncRunRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 连接器源端 ACL 周期全量重拉调度器。
 *
 * <p>设计依据：不做昂贵的源端事件级反向探测；改为复用现有时钟调度 + SYNC 任务通道，
 * 周期性把已入库文档的 ACL 快照重新拉一遍并回灌 {@code kb_item.acl_json}。
 * 权限放宽/收紧均以源端本次成功返回为准；单次拉取失败由 Python 执行面 fail-closed，
 * 保留旧快照、不放宽权限，最迟一个周期内重新生效。</p>
 *
 * <h3>调度规则</h3>
 * <ul>
 *   <li>扫描所有 {@code active} 且连接器声明 {@link Capability#ACL} 能力的数据源；</li>
 *   <li>防重叠：最近一次运行记录仍处于 accepted/processing 时跳过；</li>
 *   <li>多实例去重：Redis {@code SET NX EX} 按数据源维度抢占，TTL 取 min(周期, 1h)；</li>
 *   <li>受理后通过 {@link DataSourceUseCase#triggerAclRefresh(Long)} 派发 aclOnly=true 的 SYNC 任务。</li>
 * </ul>
 *
 * <p>开关与周期均走配置文件：{@code rag.datasource.acl-refresh.*}，默认 300s 一轮。</p>
 */
@Component
public class AclRefreshScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(AclRefreshScheduler.class);

    private static final String CLAIM_KEY_PREFIX = "rag:ds-acl-refresh-claim:";
    private static final Set<String> IN_FLIGHT_STATUSES = Set.of("accepted", "processing");
    private static final long MAX_CLAIM_TTL_SECONDS = 3600L;

    private final DataSourceRepository dataSourceRepository;
    private final SourceSyncRunRepository sourceSyncRunRepository;
    private final DataSourceUseCase dataSourceUseCase;
    private final ConnectorRegistry connectorRegistry;
    private final StringRedisTemplate redisTemplate;

    /** 总开关：关闭后不查库、不派发 ACL 重拉任务。 */
    @Value("${rag.datasource.acl-refresh.enabled:true}")
    private boolean enabled;

    /** 单轮最多扫描的数据源条数。 */
    @Value("${rag.datasource.acl-refresh.batch-size:50}")
    private int batchSize;

    /** 重拉周期（毫秒），默认 300000ms（5 分钟），同时作为分布式锁 TTL 上界。 */
    @Value("${rag.datasource.acl-refresh.interval-ms:300000}")
    private long intervalMs;

    public AclRefreshScheduler(
        DataSourceRepository dataSourceRepository,
        SourceSyncRunRepository sourceSyncRunRepository,
        DataSourceUseCase dataSourceUseCase,
        ConnectorRegistry connectorRegistry,
        StringRedisTemplate redisTemplate
    ) {
        this.dataSourceRepository = dataSourceRepository;
        this.sourceSyncRunRepository = sourceSyncRunRepository;
        this.dataSourceUseCase = dataSourceUseCase;
        this.connectorRegistry = connectorRegistry;
        this.redisTemplate = redisTemplate;
    }

    // ---- 仅测试使用：@Value 字段在无 Spring 上下文的单元测试里需要显式注入 ----
    void setEnabledForTest(boolean enabled) { this.enabled = enabled; }
    void setBatchSizeForTest(int batchSize) { this.batchSize = batchSize; }
    void setIntervalMsForTest(long intervalMs) { this.intervalMs = intervalMs; }

    /**
     * 周期触发 ACL 全量重拉。开关关闭时直接返回，不查库、不派发任务。
     */
    @Scheduled(
        fixedDelayString = "${rag.datasource.acl-refresh.interval-ms:300000}",
        initialDelayString = "${rag.datasource.acl-refresh.initial-delay-ms:30000}"
    )
    public void fireAclRefresh() {
        if (!enabled) {
            return;
        }
        List<DataSourceEntity> candidates;
        try {
            candidates = eligibleSources();
        } catch (Exception e) {
            LOGGER.warn("【ACL 周期重拉】扫描候选数据源失败", e);
            return;
        }
        if (candidates.isEmpty()) {
            return;
        }
        LOGGER.info("【ACL 周期重拉】eligible active sources={}", candidates.size());
        for (DataSourceEntity source : candidates) {
            try {
                triggerOne(source);
            } catch (Exception e) {
                LOGGER.warn("【ACL 周期重拉】派发失败 | sourceId={} | msg={}", source.getId(), e.getMessage());
            }
        }
    }

    /**
     * 过滤出启用、具备 ACL 能力的候选数据源；按 batch-size 截断。
     */
    private List<DataSourceEntity> eligibleSources() {
        List<DataSourceEntity> all = dataSourceRepository.findActiveSources();
        List<DataSourceEntity> eligible = new ArrayList<>();
        for (DataSourceEntity source : all) {
            String type = source.getSourceType();
            if (type == null || !connectorRegistry.hasCapability(type, Capability.ACL)) {
                continue;
            }
            eligible.add(source);
            if (eligible.size() >= batchSize) {
                break;
            }
        }
        return eligible;
    }

    /**
     * 对单个数据源做进行中判定 + 分布式锁抢占，然后派发 ACL 重拉任务。
     */
    private void triggerOne(DataSourceEntity source) {
        Long sourceId = source.getId();
        SourceSyncRunEntity latest = sourceSyncRunRepository.findLatestByDataSourceId(sourceId);
        if (latest != null && IN_FLIGHT_STATUSES.contains(latest.getStatus())) {
            LOGGER.debug("【ACL 周期重拉】上一批次尚未结束，跳过 | sourceId={} | runCode={}",
                sourceId, latest.getRunCode());
            return;
        }

        String claimKey = CLAIM_KEY_PREFIX + sourceId;
        long ttlSeconds = Math.min(intervalMs / 1000L, MAX_CLAIM_TTL_SECONDS);
        if (!tryClaim(claimKey, ttlSeconds)) {
            LOGGER.debug("【ACL 周期重拉】已被其它实例抢占，跳过 | sourceId={}", sourceId);
            return;
        }

        try {
            dataSourceUseCase.triggerAclRefresh(sourceId);
            LOGGER.info("【ACL 周期重拉】已受理 | sourceId={} | sourceType={}",
                sourceId, source.getSourceType());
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
            LOGGER.warn("【ACL 周期重拉】Redis 抢占不可用，降级为仅 DB 防重叠 | key={} | error={}",
                claimKey, e.getClass().getSimpleName());
            return true;
        }
    }

    private void releaseClaim(String claimKey) {
        try {
            redisTemplate.delete(claimKey);
        } catch (Exception e) {
            LOGGER.debug("【ACL 周期重拉】释放抢占键失败 | key={} | msg={}", claimKey, e.getMessage());
        }
    }
}
