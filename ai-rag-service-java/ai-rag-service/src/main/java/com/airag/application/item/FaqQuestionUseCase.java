package com.airag.application.item;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * chunk 问题生成旁路任务派生（v2.3）。
 *
 * <p>索引成功回调后调用：按 KB 级开关 enableFaqGeneration（默认 false）判断，
 * 开启时向 kb_task 插入一条 CHUNK_QUESTION pending 任务，由 Python worker 轮询消费。
 * 派生失败不阻断主流程；默认关闭，避免存量知识库无差别消耗 LLM。</p>
 */
@Component
public class FaqQuestionUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqQuestionUseCase.class);

    private final KnowledgeItemRepository knowledgeItemRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final TaskRepository taskRepository;

    public FaqQuestionUseCase(KnowledgeItemRepository knowledgeItemRepository,
                              KnowledgeBaseRepository knowledgeBaseRepository,
                              TaskRepository taskRepository) {
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.taskRepository = taskRepository;
    }

    /**
     * 索引成功后按 KB 开关派生 chunk 问题生成任务（旁路，失败不影响 indexed 状态）。
     */
    public void deriveForIndexedItem(Long itemId) {
        if (itemId == null) {
            return;
        }
        try {
            KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
            if (item == null || item.getKbId() == null) {
                return;
            }
            String configSnapshot = knowledgeBaseRepository.getConfigSnapshot(item.getKbId());
            if (!isFaqGenerationEnabled(configSnapshot)) {
                return;
            }
            // 幂等：该条目已有未终结的问题生成任务则跳过（版本升级产生新 item 会重新触发）
            if (taskRepository.existsActiveByItemAndType(itemId, TaskType.CHUNK_QUESTION)) {
                LOGGER.debug("【问题生成】跳过重复派生 | itemId={}", itemId);
                return;
            }
            int maxQuestions = readMaxQuestions(configSnapshot);

            String taskCode = "TASK_FAQG_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
            JSONObject payload = new JSONObject();
            payload.set("itemId", itemId);
            payload.set("kbId", item.getKbId());
            payload.set("faqMaxQuestions", maxQuestions);
            // 传递 KB 配置快照，Python 富化链路据此读取 LLM 配置与 think 开关
            try {
                payload.set("configSnapshot", JSONUtil.parseObj(configSnapshot));
            } catch (Exception ignored) {
                payload.set("configSnapshot", new JSONObject());
            }
            // 沿用源条目的数据来源类型；为空时回退 UPLOAD
            String sourceType = item.getSourceType() != null ? item.getSourceType() : SourceType.UPLOAD.getCode();
            taskRepository.saveTask(taskCode, TaskType.CHUNK_QUESTION, TaskStatus.PENDING,
                    itemId, item.getFileId(), sourceType, payload.toString());
            LOGGER.info("【问题生成】已派生旁路任务 | itemId={} | kbId={} | maxQuestions={}",
                    itemId, item.getKbId(), maxQuestions);
        } catch (Exception e) {
            LOGGER.warn("【问题生成】派生失败（不阻断主流程）| itemId={}", itemId, e);
        }
    }

    /** enableFaqGeneration 为显式 true 才开启，默认 false。 */
    static boolean isFaqGenerationEnabled(String configSnapshot) {
        if (configSnapshot == null || configSnapshot.isBlank()) {
            return false;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(configSnapshot);
            return Boolean.TRUE.equals(obj.getBool("enableFaqGeneration"));
        } catch (Exception e) {
            return false;
        }
    }

    /** faqMaxQuestions 钳制到 [1,5]，默认 3。 */
    static int readMaxQuestions(String configSnapshot) {
        if (configSnapshot == null || configSnapshot.isBlank()) {
            return 3;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(configSnapshot);
            Integer v = obj.getInt("faqMaxQuestions");
            return (v == null) ? 3 : Math.max(1, Math.min(5, v));
        } catch (Exception e) {
            return 3;
        }
    }

}
