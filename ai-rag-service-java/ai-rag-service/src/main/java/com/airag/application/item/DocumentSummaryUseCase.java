package com.airag.application.item;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.item.vo.DocumentSummaryVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.DocumentSummaryEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.DocumentSummaryRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 文档摘要用例。摘要为旁路能力，读写不影响知识对象 indexed 状态。
 */
@Component
public class DocumentSummaryUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentSummaryUseCase.class);

    private final DocumentSummaryRepository repository;
    private final KnowledgeItemRepository knowledgeItemRepository;

    public DocumentSummaryUseCase(DocumentSummaryRepository repository,
                                  KnowledgeItemRepository knowledgeItemRepository) {
        this.repository = repository;
        this.knowledgeItemRepository = knowledgeItemRepository;
    }

    /**
     * 索引成功后派生待生成摘要。正文内容哈希绑定到 ext_attrs.contentHash / objectKey，
     * 版本绑定到 item.currentVersion；正文变更会带来新版本，从而旧摘要进入 stale。
     */
    public void ensureForIndexedItem(Long itemId) {
        if (itemId == null) {
            return;
        }
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            return;
        }
        String version = "v" + (item.getCurrentVersion() != null ? item.getCurrentVersion() : 1);
        ensurePending(itemId, version, deriveContentHash(item));
    }

    /**
     * 为已成功索引的知识对象创建待生成摘要记录（幂等：同 item 已有 pending/generating/success 则跳过）。
     */
    public void ensurePending(Long itemId, String itemVersion, String contentHash) {
        if (itemId == null || contentHash == null || contentHash.isBlank()) {
            return;
        }
        DocumentSummaryEntity existing = repository.findCurrent(itemId);
        if (existing != null
                && ("pending".equals(existing.getStatus())
                    || "generating".equals(existing.getStatus())
                    || "success".equals(existing.getStatus())
                    || "confirmed".equals(existing.getStatus()))) {
            return;
        }
        DocumentSummaryEntity entity = new DocumentSummaryEntity();
        entity.setItemId(itemId);
        entity.setItemVersion(itemVersion);
        entity.setContentHash(contentHash);
        entity.setSummarySchemaVersion("v1");
        entity.setStatus("pending");
        entity.setCreatedAt(LocalDateTime.now());
        repository.insert(entity);
        LOGGER.info("【摘要】已创建待生成摘要 | itemId={} | version={}", itemId, itemVersion);
    }

    public DocumentSummaryVO getByItem(Long itemId) {
        DocumentSummaryEntity entity = repository.findCurrent(itemId);
        return toVO(entity);
    }

    /** 管理员确认摘要（人工确认优先，不被自动任务覆盖）。 */
    public DocumentSummaryVO confirm(Long summaryId, String confirmedSummaryJson) {
        DocumentSummaryEntity entity = requireSummary(summaryId);
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        String json = confirmedSummaryJson != null ? confirmedSummaryJson
                : entity.getGeneratedSummaryJson();
        repository.confirm(summaryId, json, userId);
        return toVO(repository.findById(summaryId));
    }

    /** 请求重新生成：把当前摘要重置为 pending，等待重新派生任务。 */
    public DocumentSummaryVO requestRegenerate(Long summaryId) {
        DocumentSummaryEntity entity = requireSummary(summaryId);
        repository.updateStatus(summaryId, entity.getStatus(), "pending", null, null, null);
        return toVO(repository.findById(summaryId));
    }

    private DocumentSummaryEntity requireSummary(Long summaryId) {
        DocumentSummaryEntity entity = repository.findById(summaryId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "摘要不存在");
        }
        return entity;
    }

    private String deriveContentHash(KnowledgeItemEntity item) {
        String extAttrs = item.getExtAttrs();
        if (extAttrs != null && !extAttrs.isBlank()) {
            try {
                cn.hutool.json.JSONObject obj = JSONUtil.parseObj(extAttrs);
                String hash = obj.getStr("contentHash");
                if (hash != null && !hash.isBlank()) {
                    return hash;
                }
            } catch (Exception ignored) {
                // fallthrough to stable fallback below
            }
        }
        // 回退：用 itemId + 版本拼接的稳定标识，保证唯一但可跨版本区分
        return "item-" + item.getId() + "-v" + (item.getCurrentVersion() != null ? item.getCurrentVersion() : 1);
    }

    private DocumentSummaryVO toVO(DocumentSummaryEntity entity) {
        if (entity == null) {
            return null;
        }
        DocumentSummaryVO vo = new DocumentSummaryVO();
        vo.setId(entity.getId());
        vo.setItemId(entity.getItemId());
        vo.setItemVersion(entity.getItemVersion());
        vo.setContentHash(entity.getContentHash());
        vo.setStatus(entity.getStatus());
        vo.setGeneratedSummaryJson(entity.getGeneratedSummaryJson());
        vo.setConfirmedSummaryJson(entity.getConfirmedSummaryJson());
        vo.setManualEditContent(entity.getManualEditContent());
        vo.setConfirmedBy(entity.getConfirmedBy());
        vo.setConfirmedAt(entity.getConfirmedAt());
        vo.setWarningCode(entity.getWarningCode());
        vo.setErrorSummary(entity.getErrorSummary());
        vo.setGeneratedAt(entity.getGeneratedAt());
        return vo;
    }
}
