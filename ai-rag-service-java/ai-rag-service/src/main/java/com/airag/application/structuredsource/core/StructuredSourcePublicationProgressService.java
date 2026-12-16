package com.airag.application.structuredsource.core;

import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationItemEntity;
import com.airag.infrastructure.repository.StructuredSourcePublicationItemRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 汇总结构化发布关联正文任务的终态，并安排声明图补锚。
 *
 * <p>该服务只持久化状态；实际 Neo4j 调用由独立补偿调度器执行，避免把网络调用放进
 * Python 回调事务中。</p>
 */
@Component
public class StructuredSourcePublicationProgressService {

    private final StructuredSourcePublicationRepository publicationRepository;
    private final StructuredSourcePublicationItemRepository publicationItemRepository;

    public StructuredSourcePublicationProgressService(
            StructuredSourcePublicationRepository publicationRepository,
            StructuredSourcePublicationItemRepository publicationItemRepository) {
        this.publicationRepository = publicationRepository;
        this.publicationItemRepository = publicationItemRepository;
    }

    /**
     * 记录正文异步任务结果，并刷新受影响发布的聚合状态。
     *
     * <p>仅在领域回调已落库后调用。回调线程只更新本地发布状态：全部正文完成才安排补锚；
     * 成功与失败混合时保持部分完成，绝不在回调事务中发起 Python 或 Neo4j 网络调用。</p>
     *
     * @param taskCode 已被领域层确认的任务编号
     * @param taskStatus 任务当前状态
     */
    public void recordTaskOutcome(String taskCode, String taskStatus) {
        if (taskCode == null || taskCode.isBlank() || taskStatus == null || taskStatus.isBlank()) {
            return;
        }
        List<StructuredSourcePublicationItemEntity> publicationItems = publicationItemRepository.findByTaskCode(taskCode);
        if (publicationItems.isEmpty()) {
            return;
        }
        String bodyStatus = bodyStatusForTask(taskStatus);
        publicationItemRepository.updateTaskStatus(taskCode, taskStatus, bodyStatus);
        for (StructuredSourcePublicationItemEntity item : publicationItems) {
            refreshPublication(item.getPublicationId());
        }
    }

    /**
     * 聚合同一发布下全部正文子项的终态。
     *
     * <p>存在待处理项时不改变发布状态；全部成功才允许进入锚点恢复；混合终态为 {@code partial}，
     * 全部失败为 {@code failed}，两者均不会安排全来源图同步。</p>
     *
     * @param publicationId 发布记录 ID
     */
    private void refreshPublication(Long publicationId) {
        if (publicationId == null) {
            return;
        }
        StructuredSourcePublicationEntity publication = publicationRepository.findById(publicationId);
        if (publication == null) {
            return;
        }
        List<StructuredSourcePublicationItemEntity> items = publicationItemRepository.findByPublicationId(publicationId);
        if (items.isEmpty()) {
            return;
        }
        if (hasPending(items)) {
            return;
        }
        if (allCompleted(items)) {
            publication.setBodyStatus("completed");
            if (!"synced".equals(publication.getAnchorStatus())) {
                publication.setAnchorStatus("pending");
                publication.setGraphNextRetryAt(LocalDateTime.now());
                publication.setPublicationStatus("partial");
            } else {
                publication.setPublicationStatus("accepted");
                publication.setCompletedAt(LocalDateTime.now());
            }
        } else if (hasCompleted(items)) {
            publication.setBodyStatus("partial");
            publication.setPublicationStatus("partial");
            publication.setGraphNextRetryAt(null);
        } else {
            publication.setBodyStatus("failed");
            publication.setPublicationStatus("failed");
            publication.setGraphNextRetryAt(null);
        }
        publicationRepository.update(publication);
    }

    private boolean hasPending(List<StructuredSourcePublicationItemEntity> items) {
        return items.stream().anyMatch(item -> "pending".equals(item.getBodyStatus()));
    }

    private boolean allCompleted(List<StructuredSourcePublicationItemEntity> items) {
        return items.stream().allMatch(item -> "completed".equals(item.getBodyStatus()));
    }

    private boolean hasCompleted(List<StructuredSourcePublicationItemEntity> items) {
        return items.stream().anyMatch(item -> "completed".equals(item.getBodyStatus()));
    }

    private String bodyStatusForTask(String taskStatus) {
        if ("success".equalsIgnoreCase(taskStatus)) {
            return "completed";
        }
        if ("failed".equalsIgnoreCase(taskStatus) || "cancelled".equalsIgnoreCase(taskStatus)) {
            return "failed";
        }
        return "pending";
    }
}
