package com.airag.infrastructure.scheduler;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.enums.SourceType;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 版本定时生效调度器：把「排期待生效」的版本在到点时切换为生效。
 *
 * <p>机制完全复用现有版本链，不引入新状态机：</p>
 * <ol>
 *   <li>扫描 kb_item_version 中 effective_state='scheduled' 且 effective_at &lt;= now 的版本。</li>
 *   <li>用 CAS（scheduled → fired）抢占，保证多实例/多轮扫描下幂等。</li>
 *   <li>写一条 {@link TaskType#ROLLBACK} 任务，payload 带 contentVersion=versionSeq；
 *       Python handle_rollback 走 effective_flag_flip 快路径，三处存储瞬时翻转 is_effective。</li>
 *   <li>任务成功回调由 KnowledgeItemDomainService.syncRollbackEffectiveVersion 把
 *       kb_item.effective_version 同步到目标版本并 bumpContent 失效缓存。</li>
 * </ol>
 *
 * <p>翻转失败由现有任务重试 / 死信链路处理（{@code TaskCompensationScheduler} /
 * {@code TaskDeadLetterScheduler}），本调度器只负责「到点投递翻转任务」；
 * CAS 已置 fired，不会重复投递。守卫开关默认开启——排期数据本身是显式行为，
 * 无存量数据受影响。</p>
 */
@Component
public class ScheduledVersionEffectiveScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ScheduledVersionEffectiveScheduler.class);

    private final KnowledgeItemRepository knowledgeItemRepository;
    private final TaskRepository taskRepository;

    /** 总开关：关闭后不再投递定时生效翻转任务（排期记录仍保留，可在重新开启后补投）。 */
    @Value("${rag.version.scheduled-effective.enabled:true}")
    private boolean enabled;

    /** 单轮最多处理条数，防止一次性投递过多任务。 */
    @Value("${rag.version.scheduled-effective.batch-size:50}")
    private int batchSize;

    public ScheduledVersionEffectiveScheduler(KnowledgeItemRepository knowledgeItemRepository,
                                               TaskRepository taskRepository) {
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.taskRepository = taskRepository;
    }

    // ---- 仅测试使用：@Value 字段在无 Spring 上下文的单元测试里需要显式注入 ----
    void setEnabledForTest(boolean enabled) { this.enabled = enabled; }
    void setBatchSizeForTest(int batchSize) { this.batchSize = batchSize; }

    /** 每 30 秒扫描一次到点的排期版本。 */
    @Scheduled(fixedDelay = 30_000, initialDelay = 10_000)
    public void fireDueVersions() {
        if (!enabled) {
            return;
        }
        java.util.List<ItemVersionEntity> due;
        try {
            due = knowledgeItemRepository.findDueScheduledVersions(batchSize);
        } catch (Exception e) {
            LOGGER.warn("【版本定时生效】扫描到点版本失败", e);
            return;
        }
        if (due == null || due.isEmpty()) {
            return;
        }
        for (ItemVersionEntity version : due) {
            try {
                fireOne(version);
            } catch (Exception e) {
                // 任务创建失败：把本轮 CAS 抢占回滚为 scheduled，下一轮扫描可重试，避免卡在 fired。
                try {
                    knowledgeItemRepository.requeueFiredVersion(version.getId());
                } catch (Exception revertEx) {
                    LOGGER.warn("【版本定时生效】抢占回滚失败 | versionRowId={} | msg={}",
                        version.getId(), revertEx.getMessage());
                }
                LOGGER.warn("【版本定时生效】投递翻转任务失败，已回退待重试 | versionRowId={} | itemId={} | msg={}",
                    version.getId(), version.getItemId(), e.getMessage());
            }
        }
    }

    /**
     * 对单个到点版本执行 CAS 抢占 + 翻转任务投递。
     *
     * <p>CAS 返回 0 表示已被其它实例或上一轮抢先处理，直接跳过，保证幂等。</p>
     */
    private void fireOne(ItemVersionEntity version) {
        int claimed = knowledgeItemRepository.fireScheduledVersion(version.getId());
        if (claimed == 0) {
            LOGGER.debug("【版本定时生效】版本已被处理，跳过 | versionRowId={}", version.getId());
            return;
        }

        JSONObject payload = JSONUtil.createObj();
        payload.set("itemId", version.getItemId());
        payload.set("contentVersion", version.getVersionSeq());
        payload.set("targetVersion", version.getVersionNo());
        payload.set("scheduledEffective", true);
        payload.set("effectiveAt", version.getEffectiveAt());

        String taskCode = "TASK_SCHEDULED_EFFECTIVE_" + version.getId()
            + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        taskRepository.saveTask(taskCode, TaskType.ROLLBACK, TaskStatus.PENDING,
            version.getItemId(), version.getFileId(), SourceType.UPLOAD, payload.toString());

        LOGGER.info("【版本定时生效】翻转任务已投递 | itemId={} | versionNo={} | versionSeq={} | taskCode={}",
            version.getItemId(), version.getVersionNo(), version.getVersionSeq(), taskCode);
    }
}
