package com.airag.controller;

import com.airag.application.datasource.SourceSyncPreviewUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.entity.SourceSyncChangeSetEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * D7：源系统全量对账兜底端点（供 Python Worker 内部调用）。
 *
 * <p>Worker 完成一次全量同步后，把源系统当前的完整 ID 清单回传，本端点生成"本地有、
 * 源端已无"的删除候选预览（{@code ready_for_review}），<b>不自动删除</b>——
 * 需管理员走既有审批链路（{@code approveDeletions}）确认后才清理。属于内网
 * {@code /internal/**} 路径，与既有任务回调同一安全约定。</p>
 *
 * <p>完整性由 {@link SourceSyncPreviewUseCase#preview} 的 {@code inventoryComplete}
 * 强校验保证：不完整清单直接拒绝，杜绝"误把部分清单当全量"造成批量误删预览。</p>
 */
@RestController
@RequestMapping("/internal/rag/datasources")
public class InternalSourceReconciliationController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalSourceReconciliationController.class);

    private final SourceSyncPreviewUseCase previewUseCase;

    public InternalSourceReconciliationController(SourceSyncPreviewUseCase previewUseCase) {
        this.previewUseCase = previewUseCase;
    }

    /**
     * 用源系统完整 ID 清单生成删除候选预览。
     */
    @PostMapping("/{sourceId}/inventory-preview")
    public ApiResponse<Map<String, Object>> createInventoryPreview(
            @PathVariable Long sourceId,
            @RequestBody InventoryRequest request) {
        if (request == null || request.getCurrentRefs() == null || request.getInventoryComplete() == null) {
            return ApiResponse.fail("400", "currentRefs 与 inventoryComplete 必填", TraceIdHolder.getOrCreate());
        }
        Set<String> refs = new LinkedHashSet<>(request.getCurrentRefs());
        SourceSyncChangeSetEntity preview =
                previewUseCase.preview(sourceId, refs, Boolean.TRUE.equals(request.getInventoryComplete()));
        LOGGER.info("【源对账】生成删除候选预览 | sourceId={} | previewId={} | refs={} | candidates={}",
                sourceId, preview.getId(), refs.size(), preview.getDeletionCandidateCount());
        return ApiResponse.success(Map.of(
                "previewId", preview.getId(),
                "status", preview.getStatus(),
                "deletionCandidateCount", preview.getDeletionCandidateCount(),
                "checksum", preview.getChecksum()), TraceIdHolder.getOrCreate());
    }

    /** 源系统完整清单回传体。 */
    public static class InventoryRequest {
        /** 源系统当前存在的全部 sourceRef 列表。 */
        private java.util.List<String> currentRefs;
        /** 调用方声明本次清单是否为完整清单；false 一律拒绝。 */
        private Boolean inventoryComplete;

        public java.util.List<String> getCurrentRefs() {
            return currentRefs;
        }

        public void setCurrentRefs(java.util.List<String> currentRefs) {
            this.currentRefs = currentRefs;
        }

        public Boolean getInventoryComplete() {
            return inventoryComplete;
        }

        public void setInventoryComplete(Boolean inventoryComplete) {
            this.inventoryComplete = inventoryComplete;
        }
    }
}
