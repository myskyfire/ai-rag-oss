package com.airag.domain.retention;

import com.airag.domain.search.service.SearchDomainService;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 保留期与自动归档（能力 3）。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 3。</p>
 *
 * <h3>三条策略</h3>
 * <ol>
 *   <li><b>自动归档</b>：新鲜度低于阈值且持续 N 天 → {@code lifecycle_state=archived}，
 *       从默认检索范围排除，数据与索引都保留。</li>
 *   <li><b>到期清理</b>：知识库显式配置 {@code ext_attrs.retentionDays}，条目创建满该天数
 *       → {@code pending_purge}，进入宽限期。</li>
 *   <li><b>回收站</b>：{@code pending_purge} 满宽限期 → 创建 {@code delete_index} 任务
 *       物理清理 Qdrant / OpenSearch / Neo4j 副本。</li>
 * </ol>
 *
 * <h3>为什么默认全部关闭</h3>
 * <p>归档会改变检索可见性，清理会真删数据，两者都是<b>用户可感知</b>的行为变更。
 * 统一约束第 1 条要求「新能力上线不改变既有行为」，因此这里用三个独立开关
 * （总开关 / 归档开关 / 清理开关），可以分别灰度。</p>
 *
 * <h3>为什么归档不动索引</h3>
 * <p>方案验收标准 2 明确要求「恢复归档后重新进入检索范围，<b>无需重建索引</b>」。
 * 归档只改一列状态，Qdrant / OpenSearch / Neo4j 中的向量与图数据原封不动。</p>
 *
 * <h3>为什么清理必须先确认副本已清</h3>
 * <p>方案验收标准 3。这里复用已有的 {@code delete_index} 任务类型——它已经实现了
 * 「删副本 + 失败写 kb_replica_compensation 由调度器重放」的完整链路，
 * 不另起一套清理逻辑。</p>
 */
@Service
public class RetentionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RetentionService.class);

    /** 归档判定使用的默认衰减参数，与检索侧全局默认值保持一致。 */
    private static final String DEFAULT_DECAY_MODEL = "EXP";
    private static final int DEFAULT_DECAY_HALF_LIFE_DAYS = 365;
    private static final double DEFAULT_INITIAL_CONFIDENCE = 1.0D;

    private final RetentionProperties properties;
    private final KnowledgeItemRepository itemRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final TaskRepository taskRepository;
    private final PythonServiceGateway pythonGateway;

    public RetentionService(RetentionProperties properties,
                            KnowledgeItemRepository itemRepository,
                            KnowledgeBaseRepository knowledgeBaseRepository,
                            TaskRepository taskRepository,
                            PythonServiceGateway pythonGateway) {
        this.properties = properties;
        this.itemRepository = itemRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.taskRepository = taskRepository;
        this.pythonGateway = pythonGateway;
    }

    public RetentionProperties getProperties() {
        return properties;
    }

    /**
     * 执行一轮保留期策略（归档 + 到期 + 清理）。
     *
     * <p>供每日定时任务调用。每一步都是独立的 try-catch：归档失败不能阻断清理，
     * 清理失败也不能影响归档结果——三者互不依赖。</p>
     *
     * @return 本轮执行结果
     */
    public RetentionRunResult runOnce() {
        RetentionRunResult result = new RetentionRunResult();
        if (!properties.isEnabled()) {
            LOGGER.debug("【保留期】总开关关闭，跳过本轮");
            return result;
        }
        if (properties.isArchiveEnabled()) {
            try {
                applyArchive(result);
            } catch (Exception e) {
                LOGGER.warn("【保留期】自动归档执行失败，本轮跳过", e);
            }
        } else {
            LOGGER.debug("【保留期】归档开关关闭，跳过自动归档");
        }
        if (properties.isPurgeEnabled()) {
            try {
                applyRetentionExpiry(result);
            } catch (Exception e) {
                LOGGER.warn("【保留期】到期标记执行失败，本轮跳过", e);
            }
            try {
                applyPurge(result);
            } catch (Exception e) {
                LOGGER.warn("【保留期】物理清理执行失败，本轮跳过", e);
            }
        } else {
            LOGGER.debug("【保留期】清理开关关闭，跳过到期与清理");
        }
        if (result.hasAction()) {
            LOGGER.info("【保留期】本轮完成 | {}", result);
        }
        return result;
    }

    // ══════════════════════════════════════════════════════════════════
    // 策略 1：自动归档
    // ══════════════════════════════════════════════════════════════════

    /**
     * 把「新鲜度已低于阈值且持续时间足够长」的条目归档。
     *
     * <p>判定口径与检索接口完全一致（共用 {@link SearchDomainService#computeFreshness}），
     * 否则会出现「检索显示 FRESH、却被归档」的自相矛盾。</p>
     *
     * <p><b>只处理配置了保留期的知识库</b>吗？不——归档策略的语义是「知识过时」，
     * 对所有知识库都成立。但为了安全，这里仍然只处理**显式开启归档**
     * （{@code rag.retention.archive-enabled=true}）后的数据，且默认阈值取 0.2 /
     * 30 天，确保不会一上线就批量归档。</p>
     */
    private void applyArchive(RetentionRunResult result) {
        int batchSize = Math.max(1, properties.getBatchSize());
        double threshold = properties.getStaleThreshold();
        // 归档的隐含条件：条目年龄必须已经超过「半衰期 → 阈值」所需的天数 + 缓冲天数。
        // 提前算出来下推到 SQL，避免把全表条目都拉进内存再逐条算新鲜度。
        int requiredAgeDays = estimateAgeDaysBelowThreshold(threshold)
                + Math.max(0, properties.getArchiveAfterStaleDays());
        LocalDateTime ageCutoff = LocalDateTime.now().minusDays(requiredAgeDays);

        Long cursor = null;
        while (true) {
            List<KnowledgeItemEntity> batch =
                    itemRepository.findByLifecycleStateAfterId(
                            LifecycleState.ACTIVE.getCode(), cursor, batchSize);
            if (batch.isEmpty()) {
                break;
            }
            for (KnowledgeItemEntity item : batch) {
                cursor = item.getId();
                result.incrementScanned();
                try {
                    if (shouldArchive(item, threshold, ageCutoff)) {
                        int updated = itemRepository.updateLifecycleState(
                                item.getId(),
                                LifecycleState.ACTIVE.getCode(),
                                LifecycleState.ARCHIVED.getCode(),
                                LocalDateTime.now());
                        if (updated > 0) {
                            result.incrementArchived();
                            LOGGER.info("【保留期】已归档 | itemId={} | kbId={} | title={}",
                                    item.getId(), item.getKbId(), item.getTitle());
                        } else {
                            // 状态被并发流程改掉（例如用户刚好更新了文档），跳过不重试
                            result.incrementSkipped();
                        }
                    }
                } catch (Exception e) {
                    result.incrementFailed();
                    LOGGER.warn("【保留期】归档失败 | itemId={}", item.getId(), e);
                }
            }
            if (batch.size() < batchSize) {
                break;
            }
        }
    }

    /**
     * 判断单条目是否应被归档。
     *
     * @param item      条目
     * @param threshold 新鲜度阈值
     * @param ageCutoff 年龄下限（早于此刻创建的条目才有资格被归档）
     */
    private boolean shouldArchive(KnowledgeItemEntity item, double threshold, LocalDateTime ageCutoff) {
        LocalDateTime createdAt = resolveCreatedAt(item);
        if (createdAt == null || createdAt.isAfter(ageCutoff)) {
            return false;
        }
        long ageDays = Math.max(0, ChronoUnit.DAYS.between(createdAt, LocalDateTime.now()));

        String decayModel = resolveDecayModel(item);
        if ("NONE".equalsIgnoreCase(decayModel)) {
            // 显式声明「不衰减」的条目永不归档——这是用户主动设置的永久知识
            return false;
        }
        int halfLifeDays = resolveHalfLifeDays(item);
        double initialConfidence = resolveInitialConfidence(item);
        double freshness = SearchDomainService.computeFreshness(
                decayModel, ageDays, halfLifeDays, initialConfidence);
        return freshness < threshold;
    }

    /**
     * 按 EXP 衰减反推「新鲜度降到阈值以下」需要多少天。
     *
     * <p>用于把年龄条件下推到 SQL。取 EXP 是因为它是默认模型中衰减最快的一种常见形态
     * （GAUSS 更快，但配置罕见）；这里宁可低估天数少归档，也不可高估把新数据卷进来。</p>
     *
     * <p>推导：{@code threshold = 0.5^(d/h)} → {@code d = h * log2(1/threshold)}。</p>
     */
    private int estimateAgeDaysBelowThreshold(double threshold) {
        if (threshold <= 0) {
            // 阈值为 0 表示永不判 STALE，年龄条件退回默认半衰期，避免出现负数
            return DEFAULT_DECAY_HALF_LIFE_DAYS;
        }
        double ratio = Math.min(1.0D, Math.max(1.0E-9D, threshold));
        double days = DEFAULT_DECAY_HALF_LIFE_DAYS * (Math.log(1.0D / ratio) / Math.log(2.0D));
        return (int) Math.ceil(days);
    }

    // ══════════════════════════════════════════════════════════════════
    // 策略 2：到期标记（进入宽限期）
    // ══════════════════════════════════════════════════════════════════

    /**
     * 把超过知识库保留期天数的条目置为 {@code pending_purge}。
     *
     * <p><b>只处理显式配置了 {@code ext_attrs.retentionDays} 的知识库</b>
     * （方案验收标准 4）。未配置的知识库一律不动——这是最关键的防误删设计。</p>
     *
     * <p>这里只改状态、不碰副本。真正清理在 {@link #applyPurge} 里做，
     * 中间隔着宽限期，给用户留出恢复窗口。</p>
     */
    private void applyRetentionExpiry(RetentionRunResult result) {
        List<Long> kbIds = knowledgeBaseRepository.findKbIdsWithRetention();
        if (kbIds.isEmpty()) {
            LOGGER.debug("【保留期】没有知识库配置 retentionDays，跳过到期标记");
            return;
        }
        LOGGER.info("【保留期】到期标记开始 | 配置保留期的知识库数={}", kbIds.size());

        for (Long kbId : kbIds) {
            try {
                Integer retentionDays = knowledgeBaseRepository.getRetentionDays(kbId);
                if (retentionDays == null) {
                    continue;
                }
                LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays.longValue());
                expireOneKb(kbId, cutoff, result);
            } catch (Exception e) {
                LOGGER.warn("【保留期】到期标记失败 | kbId={}", kbId, e);
            }
        }
    }

    private void expireOneKb(Long kbId, LocalDateTime cutoff, RetentionRunResult result) {
        int batchSize = Math.max(1, properties.getBatchSize());
        List<KnowledgeItemEntity> candidates =
                itemRepository.findByKbIdAndLifecycleState(
                        kbId, LifecycleState.ACTIVE.getCode(), batchSize);
        for (KnowledgeItemEntity item : candidates) {
            result.incrementScanned();
            LocalDateTime createdAt = resolveCreatedAt(item);
            if (createdAt == null || !createdAt.isBefore(cutoff)) {
                continue;
            }
            try {
                int updated = itemRepository.updateLifecycleState(
                        item.getId(),
                        LifecycleState.ACTIVE.getCode(),
                        LifecycleState.PENDING_PURGE.getCode(),
                        LocalDateTime.now());
                if (updated > 0) {
                    result.incrementPendingPurged();
                    LOGGER.info("【保留期】已进入待清理 | itemId={} | kbId={} | createdAt={} | title={}",
                            item.getId(), kbId, createdAt, item.getTitle());
                } else {
                    result.incrementSkipped();
                }
            } catch (Exception e) {
                result.incrementFailed();
                LOGGER.warn("【保留期】到期标记失败 | itemId={}", item.getId(), e);
            }
        }
    }

    // ══════════════════════════════════════════════════════════════════
    // 策略 3：物理清理
    // ══════════════════════════════════════════════════════════════════

    /**
     * 对宽限期已满的 {@code pending_purge} 条目创建副本清理任务。
     *
     * <p>复用 {@code delete_index} 任务类型而不是直接调 Python 删除接口：
     * 该任务类型已经实现了失败重试与 {@code kb_replica_compensation} 兜底，
     * 清理这种不可逆操作必须走这条有补偿的链路。</p>
     */
    private void applyPurge(RetentionRunResult result) {
        LocalDateTime graceCutoff = LocalDateTime.now().minusDays(
                Math.max(0, properties.getPurgeGraceDays()));
        List<KnowledgeItemEntity> expired = itemRepository.findLifecycleExpired(
                LifecycleState.PENDING_PURGE.getCode(), graceCutoff,
                Math.max(1, properties.getBatchSize()));
        if (expired.isEmpty()) {
            LOGGER.debug("【保留期】无宽限期已满的待清理条目");
            return;
        }
        LOGGER.info("【保留期】物理清理开始 | 到期条目数={}", expired.size());

        for (KnowledgeItemEntity item : expired) {
            result.incrementScanned();
            try {
                purgeOneItem(item, result);
            } catch (Exception e) {
                result.incrementFailed();
                LOGGER.warn("【保留期】物理清理失败 | itemId={}", item.getId(), e);
            }
        }
    }

    /**
     * 清理单个条目的索引副本并软删元数据。
     *
     * <p>顺序很重要：<b>先建 delete_index 任务、再软删</b>。反过来的话，一旦任务创建失败，
     * 数据已被标记删除但索引副本还在——检索仍能命中一条「数据库里已不存在」的脏数据。</p>
     */
    private void purgeOneItem(KnowledgeItemEntity item, RetentionRunResult result) {
        // 已有活跃 delete_index 任务时跳过，避免重复清理
        if (taskRepository.hasActiveTaskForItem(item.getId())) {
            LOGGER.debug("【保留期】条目已有活跃任务，跳过清理 | itemId={}", item.getId());
            result.incrementSkipped();
            return;
        }
        List<String> vectorIds = new ArrayList<String>();
        List<String> chunkIds = new ArrayList<String>();
        List<ItemChunkEntity> chunks = itemRepository.listAllChunksByItemId(item.getId());
        if (chunks != null) {
            for (ItemChunkEntity chunk : chunks) {
                if (chunk.getVectorId() != null && !chunk.getVectorId().isBlank()) {
                    vectorIds.add(chunk.getVectorId());
                }
                String chunkId = chunk.getChunkId() != null && !chunk.getChunkId().isBlank()
                        ? chunk.getChunkId()
                        : chunk.getVectorId();
                if (chunkId != null && !chunkId.isBlank()) {
                    chunkIds.add(chunkId);
                }
            }
        }
        if (vectorIds.isEmpty() && chunkIds.isEmpty()) {
            // 从未成功切片（解析失败/未解析）的条目没有副本可清，直接软删元数据即可
            itemRepository.softDelete(item.getId());
            result.incrementPurged();
            LOGGER.info("【保留期】条目无索引副本，直接清理元数据 | itemId={}", item.getId());
            return;
        }

        TaskEntity task = taskRepository.createDeleteIndexTask(
                item.getId(), item.getFileId(), vectorIds, chunkIds);
        try {
            pythonGateway.notifyTask(task.getTaskCode());
        } catch (Exception e) {
            // 通知失败不阻断本地软删：delete_index 任务已在库里，补偿调度器会重放
            LOGGER.warn("【保留期】通知 Python 清理任务失败，将由补偿调度器兜底 | taskCode={}",
                    task.getTaskCode(), e);
        }
        itemRepository.softDelete(item.getId());
        result.incrementPurged();
        LOGGER.info("【保留期】已提交物理清理 | itemId={} | taskCode={} | vectors={} | chunks={}",
                item.getId(), task.getTaskCode(), vectorIds.size(), chunkIds.size());
    }

    // ══════════════════════════════════════════════════════════════════
    // 新鲜度参数解析（与 SearchDomainService 的优先级保持一致）
    // ══════════════════════════════════════════════════════════════════

    /**
     * 取条目创建时间；缺失时回退 {@code updated_at}。
     *
     * <p>回退而不是返回 null 并跳过：历史数据里确实存在 {@code created_at} 为空的记录，
     * 若直接跳过，这些条目将永远无法被任何策略处理，变成治理盲区。用 {@code updated_at}
     * 作为次选是安全的——它只会让条目「显得更年轻」，从而更晚被归档。</p>
     */
    private LocalDateTime resolveCreatedAt(KnowledgeItemEntity item) {
        if (item == null) {
            return null;
        }
        return item.getCreatedAt() != null ? item.getCreatedAt() : item.getUpdateTime();
    }

    /**
     * 解析条目的衰减模型，优先级：{@code ext_attrs.decayModel} &gt; 全局默认 EXP。
     */
    private String resolveDecayModel(KnowledgeItemEntity item) {
        Object raw = readExtAttr(item, "decayModel");
        if (raw == null) {
            return DEFAULT_DECAY_MODEL;
        }
        String value = String.valueOf(raw).trim();
        return value.isEmpty() ? DEFAULT_DECAY_MODEL : value;
    }

    /**
     * 解析半衰期天数，优先级：{@code ext_attrs.decayHalfLifeDays} &gt; 全局默认 365。
     */
    private int resolveHalfLifeDays(KnowledgeItemEntity item) {
        Object raw = readExtAttr(item, "decayHalfLifeDays");
        Integer parsed = toInt(raw);
        if (parsed == null || parsed <= 0) {
            return DEFAULT_DECAY_HALF_LIFE_DAYS;
        }
        return parsed;
    }

    /**
     * 解析初始可信度，优先级：{@code ext_attrs.initialConfidence} &gt; 全局默认 1.0。
     */
    private double resolveInitialConfidence(KnowledgeItemEntity item) {
        Object raw = readExtAttr(item, "initialConfidence");
        Double parsed = toDouble(raw);
        if (parsed == null || parsed <= 0 || parsed > 1.0D) {
            return DEFAULT_INITIAL_CONFIDENCE;
        }
        return parsed;
    }

    /**
     * 从条目 {@code ext_attrs} 中读取一个键；解析失败返回 null。
     *
     * <p>用单次解析 + 缓存的思路会更快，但这里每条目只解析一次、调用三次的场景下，
     * 直接解析三次比引入缓存简单得多，也不会出现「缓存与实体不同步」的问题。</p>
     */
    private Object readExtAttr(KnowledgeItemEntity item, String key) {
        if (item == null || item.getExtAttrs() == null || item.getExtAttrs().isBlank()) {
            return null;
        }
        try {
            cn.hutool.json.JSONObject json = cn.hutool.json.JSONUtil.parseObj(item.getExtAttrs());
            return json.get(key);
        } catch (Exception e) {
            // ext_attrs 是人工可编辑的，损坏概率不低；损坏时退回全局默认值
            LOGGER.debug("【保留期】解析 ext_attrs 失败 | itemId={}", item.getId());
            return null;
        }
    }

    private Integer toInt(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return Integer.valueOf(((Number) raw).intValue());
        }
        try {
            return Integer.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Double toDouble(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return Double.valueOf(((Number) raw).doubleValue());
        }
        try {
            return Double.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ══════════════════════════════════════════════════════════════════
    // 手动操作
    // ══════════════════════════════════════════════════════════════════

    /**
     * 手动归档单个条目。
     *
     * <p>不检查 {@link RetentionProperties#isEnabled()}：手动操作是用户的显式意图，
     * 开关只约束自动策略。若手动操作也被开关拦住，用户会无法处理「策略没开但这条
     * 文档确实该下线」的场景。</p>
     *
     * @param itemId 条目 ID
     * @return true=状态已变更；false=条目不存在或已是目标状态
     */
    public boolean archiveItem(Long itemId) {
        if (itemId == null) {
            return false;
        }
        int updated = itemRepository.updateLifecycleState(
                itemId, null, LifecycleState.ARCHIVED.getCode(), LocalDateTime.now());
        if (updated > 0) {
            LOGGER.info("【保留期】手动归档 | itemId={}", itemId);
        }
        return updated > 0;
    }

    /**
     * 恢复归档条目回 {@code active}。
     *
     * <p>方案验收标准 2：恢复后重新进入检索范围，<b>无需重建索引</b>。
     * 因此这里只改状态，不触发任何 reindex。</p>
     *
     * @param itemId 条目 ID
     * @return true=状态已变更
     */
    public boolean restoreItem(Long itemId) {
        if (itemId == null) {
            return false;
        }
        int updated = itemRepository.updateLifecycleState(
                itemId, null, LifecycleState.ACTIVE.getCode(), LocalDateTime.now());
        if (updated > 0) {
            LOGGER.info("【保留期】恢复条目 | itemId={}", itemId);
        }
        return updated > 0;
    }
}
