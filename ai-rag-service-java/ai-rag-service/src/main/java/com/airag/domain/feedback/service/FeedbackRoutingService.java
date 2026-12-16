package com.airag.domain.feedback.service;

import com.airag.domain.enums.FeedbackCategory;
import com.airag.infrastructure.entity.FeedbackLogEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 反馈分流规则：按 category 算出「谁处理 + 做什么」。
 *
 * <p>系统只「建议」处理人，不做强制指派，避免无人认领的反馈卡死。
 * owner 兜底链：文档 owner → 知识库 owner → 管理员（以 -1 表示，前端显示为「管理员」）。</p>
 */
@Service
public class FeedbackRoutingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(FeedbackRoutingService.class);
    private static final Long ADMIN_ASSIGNEE = -1L;

    private final KnowledgeItemRepository knowledgeItemRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public FeedbackRoutingService(KnowledgeItemRepository knowledgeItemRepository,
                                  KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /**
     * 给反馈实体填充派生分派字段（瞬态，不落库）。
     */
    public void enrich(FeedbackLogEntity feedback) {
        if (feedback == null) return;
        FeedbackCategory cat = FeedbackCategory.fromCode(feedback.getCategory());
        feedback.setAssigneeRole(resolveRole(cat));
        feedback.setSuggestedAction(resolveAction(cat));
        feedback.setSuggestedAssignee(resolveAssignee(feedback));
    }

    /** 按分类归入 4 条处理路径的角色标识。 */
    private String resolveRole(FeedbackCategory cat) {
        return switch (cat) {
            case STALE, SOURCE_ISSUE, MISSING -> "content_owner";
            case INCORRECT, IRRELEVANT -> "retrieval_dev";
            case UNSAFE -> "admin";
            case HELPFUL -> "none";
        };
    }

    /** 人类可读的处理建议。 */
    private String resolveAction(FeedbackCategory cat) {
        return switch (cat) {
            case STALE -> "内容过时：核对命中文档，更新或下线后重新入库重建向量";
            case SOURCE_ISSUE -> "来源问题：检查数据源配置，修复或替换来源";
            case MISSING -> "信息缺失：补充相关文档或知识条目";
            case INCORRECT -> "回答错误：判断是召回问题还是文档问题，转评测用例回归";
            case IRRELEVANT -> "结果不相关：检查召回/排序策略，转评测用例回归";
            case UNSAFE -> "不安全内容：立即下线并加过滤规则（最高优先级）";
            case HELPFUL -> "有帮助：仅计入质量趋势，无需人工处理";
        };
    }

    /**
     * owner 兜底链：文档 owner → 知识库 owner → 管理员。
     * 仅当反馈关联到具体文档时走前两级；检索侧/统计侧直接给管理员或空。
     */
    private Long resolveAssignee(FeedbackLogEntity feedback) {
        FeedbackCategory cat = FeedbackCategory.fromCode(feedback.getCategory());
        if (cat == FeedbackCategory.HELPFUL) {
            return null; // 统计侧无需处理人
        }
        if (cat == FeedbackCategory.UNSAFE) {
            return ADMIN_ASSIGNEE; // 合规侧直接管理员
        }

        // 内容侧/检索侧：尝试按关联文档定位 owner
        Long itemId = feedback.getRelatedItemId();
        if (itemId != null) {
            try {
                KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
                if (item != null && isValidOwner(item.getOwnerId())) {
                    return item.getOwnerId();
                }
                Long kbId = item != null ? item.getKbId() : null;
                Long kbOwner = resolveKbOwner(kbId);
                if (kbOwner != null) return kbOwner;
            } catch (Exception e) {
                LOGGER.warn("【反馈分流】查文档 owner 失败 | itemId={} | err={}", itemId, e.getMessage());
            }
        }
        // 没有文档关联，退回知识库 owner（若能拿到 kbId）或管理员
        return ADMIN_ASSIGNEE;
    }

    private Long resolveKbOwner(Long kbId) {
        if (kbId == null) return null;
        try {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
            if (kb == null || !isValidOwner(kb.getOwnerId())) return null;
            return kb.getOwnerId();
        } catch (Exception e) {
            LOGGER.warn("【反馈分流】查知识库 owner 失败 | kbId={} | err={}", kbId, e.getMessage());
            return null;
        }
    }

    /** owner 为 null 或 0 视为未设置（历史数据大量为 0），不当作有效处理人。 */
    private boolean isValidOwner(Long ownerId) {
        return ownerId != null && ownerId > 0;
    }
}
