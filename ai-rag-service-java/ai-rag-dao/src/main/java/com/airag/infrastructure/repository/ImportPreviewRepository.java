package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.ImportPreviewEntity;
import com.airag.infrastructure.mapper.ImportPreviewMapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

/**
 * 导入预览草稿数据访问层。
 *
 * <p>只负责草稿的创建、查询与状态推进；不涉及正式知识对象的写入。</p>
 */
@Repository
public class ImportPreviewRepository {

    private final ImportPreviewMapper mapper;

    public ImportPreviewRepository(ImportPreviewMapper mapper) {
        this.mapper = mapper;
    }

    public void insert(ImportPreviewEntity entity) {
        mapper.insert(entity);
    }

    public ImportPreviewEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public ImportPreviewEntity findByCode(String previewCode) {
        return mapper.selectOne(new LambdaQueryWrapper<ImportPreviewEntity>()
                .eq(ImportPreviewEntity::getPreviewCode, previewCode)
                .last("limit 1"));
    }

    public int updateStatus(Long id, String fromStatus, String toStatus, LocalDateTime committedAt) {
        LambdaUpdateWrapper<ImportPreviewEntity> wrapper = new LambdaUpdateWrapper<ImportPreviewEntity>()
                .eq(ImportPreviewEntity::getId, id)
                .eq(ImportPreviewEntity::getStatus, fromStatus)
                .set(ImportPreviewEntity::getStatus, toStatus)
                .set(ImportPreviewEntity::getUpdatedAt, LocalDateTime.now());
        if (committedAt != null) {
            wrapper.set(ImportPreviewEntity::getCommittedAt, committedAt);
        }
        return mapper.update(null, wrapper);
    }

    public int updateResult(Long id, String fromStatus, String status, String parserName,
                            String parserVersion, String resultSummaryJson) {
        return mapper.update(null, new LambdaUpdateWrapper<ImportPreviewEntity>()
                .eq(ImportPreviewEntity::getId, id)
                .eq(ImportPreviewEntity::getStatus, fromStatus)
                .set(ImportPreviewEntity::getStatus, status)
                .set(ImportPreviewEntity::getParserName, parserName)
                .set(ImportPreviewEntity::getParserVersion, parserVersion)
                .set(ImportPreviewEntity::getResultSummaryJson, resultSummaryJson)
                .set(ImportPreviewEntity::getUpdatedAt, LocalDateTime.now()));
    }
}
