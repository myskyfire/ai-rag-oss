package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.DocumentSummaryEntity;
import com.airag.infrastructure.mapper.DocumentSummaryMapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

/**
 * 文档摘要数据访问层。摘要为旁路数据，不影响知识对象状态。
 */
@Repository
public class DocumentSummaryRepository {

    private final DocumentSummaryMapper mapper;

    public DocumentSummaryRepository(DocumentSummaryMapper mapper) {
        this.mapper = mapper;
    }

    public void insert(DocumentSummaryEntity entity) {
        mapper.insert(entity);
    }

    public DocumentSummaryEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public DocumentSummaryEntity findCurrent(Long itemId) {
        return mapper.selectOne(new LambdaQueryWrapper<DocumentSummaryEntity>()
                .eq(DocumentSummaryEntity::getItemId, itemId)
                .orderByDesc(DocumentSummaryEntity::getId)
                .last("limit 1"));
    }

    public int updateStatus(Long id, String fromStatus, String toStatus, String generatedSummaryJson,
                            String warningCode, String errorSummary) {
        return mapper.update(null, new LambdaUpdateWrapper<DocumentSummaryEntity>()
                .eq(DocumentSummaryEntity::getId, id)
                .eq(DocumentSummaryEntity::getStatus, fromStatus)
                .set(DocumentSummaryEntity::getStatus, toStatus)
                .set(DocumentSummaryEntity::getGeneratedSummaryJson, generatedSummaryJson)
                .set(DocumentSummaryEntity::getWarningCode, warningCode)
                .set(DocumentSummaryEntity::getErrorSummary, errorSummary)
                .set(DocumentSummaryEntity::getGeneratedAt, LocalDateTime.now())
                .set(DocumentSummaryEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public int confirm(Long id, String confirmedSummaryJson, Long confirmedBy) {
        return mapper.update(null, new LambdaUpdateWrapper<DocumentSummaryEntity>()
                .eq(DocumentSummaryEntity::getId, id)
                .set(DocumentSummaryEntity::getStatus, "confirmed")
                .set(DocumentSummaryEntity::getConfirmedSummaryJson, confirmedSummaryJson)
                .set(DocumentSummaryEntity::getConfirmedBy, confirmedBy)
                .set(DocumentSummaryEntity::getConfirmedAt, LocalDateTime.now())
                .set(DocumentSummaryEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public int markStaleByItemId(Long itemId) {
        return mapper.update(null, new LambdaUpdateWrapper<DocumentSummaryEntity>()
                .eq(DocumentSummaryEntity::getItemId, itemId)
                .in(DocumentSummaryEntity::getStatus, "pending", "generating", "success")
                .set(DocumentSummaryEntity::getStatus, "stale")
                .set(DocumentSummaryEntity::getUpdatedAt, LocalDateTime.now()));
    }
}
