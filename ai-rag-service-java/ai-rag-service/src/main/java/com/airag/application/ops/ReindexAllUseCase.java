package com.airag.application.ops;

import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 以 MySQL(kb_item) 为权威源的全量重建入口。
 *
 * <p>设计依据：{@code RAG无MQ与MQ选型评估及接口风险矩阵.md} §9.5 reindex 风险治理，
 * 以及底座缺口"全量重建 + 三方一致性对账"。</p>
 *
 * <h3>为什么不直接改向量库，而是逐条走 reindex()</h3>
 * <ol>
 *   <li>复用单条 reindex 的既有链路：版本递增、双写 Qdrant→OpenSearch、chunk 序号生成都串行完成；</li>
 *   <li>每条都是独立异步任务（kb_task），天然可重试、可补偿、可限流，不会一个长事务锁死全库；</li>
 *   <li>MQ 打开时这些任务自动走 MQ 削峰，关闭时走 HTTP+Scheduler——与任务驱动通道解耦。</li>
 * </ol>
 *
 * <h3>安全约束</h3>
 * <ul>
 *   <li>必须显式传 confirm=true 才执行，避免误触全量重建；</li>
 *   <li>maxItems 硬上限（默认 500），防止一次性灌爆任务队列；分批多次调用即可覆盖全库；</li>
 *   <li>按 id 游标分页（不依赖分页插件的 total），支持从 lastId 续跑。</li>
 * </ul>
 */
@Service
public class ReindexAllUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReindexAllUseCase.class);
    private static final int DEFAULT_MAX_ITEMS = 500;
    private static final int HARD_MAX_ITEMS = 2000;

    private final KnowledgeItemRepository itemRepository;
    private final KnowledgeItemWriteUseCase writeUseCase;

    public ReindexAllUseCase(KnowledgeItemRepository itemRepository,
                             KnowledgeItemWriteUseCase writeUseCase) {
        this.itemRepository = itemRepository;
        this.writeUseCase = writeUseCase;
    }

    /**
     * 全量重建（分批）。
     *
     * @param confirm      安全闸：必须为 true 才真正执行
     * @param kbId         可选：限定某个知识库
     * @param reviewStatus 可选：限定审批态（如 published），为空则不限
     * @param lastId       游标：上次扫到的最大 id，0 表示从头
     * @param maxItems     本批最大条数（1~2000）
     * @return 执行结果：扫描数、已入队数、失败数、下一批游标
     */
    public Map<String, Object> reindexAll(boolean confirm, Long kbId, String reviewStatus,
                                          long lastId, int maxItems) {
        if (!confirm) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("accepted", false);
            refused.put("message", "需要 confirm=true 才会执行全量重建（防误触）");
            return refused;
        }

        int limit = Math.max(1, Math.min(maxItems > 0 ? maxItems : DEFAULT_MAX_ITEMS, HARD_MAX_ITEMS));
        List<KnowledgeItemEntity> items = itemRepository.selectByIdCursor(kbId, reviewStatus, lastId, limit);
        if (items.isEmpty()) {
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("accepted", true);
            done.put("scanned", 0);
            done.put("message", "本批无待重建条目（已到末尾）");
            done.put("nextCursor", lastId);
            done.put("hasMore", false);
            return done;
        }

        int enqueued = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
        long cursor = lastId;

        for (KnowledgeItemEntity item : items) {
            cursor = Math.max(cursor, item.getId() == null ? 0L : item.getId());
            try {
                writeUseCase.reindex(item.getId());
                enqueued++;
            } catch (Exception e) {
                failed++;
                String err = "itemId=" + item.getId() + " | " + e.getMessage();
                errors.add(err.length() > 200 ? err.substring(0, 200) : err);
                LOGGER.warn("【全量重建】单条入队失败，继续后续 | itemId={} | reason={}",
                        item.getId(), e.getMessage());
            }
        }

        // 还有更多：本批拉满 limit 就认为可能还有
        boolean hasMore = items.size() >= limit;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accepted", true);
        result.put("scanned", items.size());
        result.put("enqueued", enqueued);
        result.put("failed", failed);
        result.put("errors", errors);
        result.put("nextCursor", cursor);
        result.put("hasMore", hasMore);
        result.put("message", "已入队 " + enqueued + " 条重建任务" + (hasMore ? "，请用 nextCursor 拉下一批" : "，本批为最后一批"));
        return result;
    }
}
