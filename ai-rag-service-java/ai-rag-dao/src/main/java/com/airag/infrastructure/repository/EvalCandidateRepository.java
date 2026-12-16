package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.common.response.PageVO;
import com.airag.infrastructure.entity.EvalCandidateEntity;
import com.airag.infrastructure.mapper.EvalCandidateMapper;

import java.time.LocalDateTime;

import org.springframework.stereotype.Repository;

@Repository
public class EvalCandidateRepository {
    private final EvalCandidateMapper mapper;

    public EvalCandidateRepository(EvalCandidateMapper mapper) {
        this.mapper = mapper;
    }

    public EvalCandidateEntity upsert(EvalCandidateEntity candidate) {
        EvalCandidateEntity existing = mapper.selectOne(new LambdaQueryWrapper<EvalCandidateEntity>()
                .eq(EvalCandidateEntity::getDedupeKey, candidate.getDedupeKey()).last("limit 1"));
        if (existing == null) {
            mapper.insert(candidate);
            return candidate;
        }
        mapper.update(null, new LambdaUpdateWrapper<EvalCandidateEntity>()
                .eq(EvalCandidateEntity::getId, existing.getId())
                .set(EvalCandidateEntity::getOccurrenceCount, (existing.getOccurrenceCount() == null ? 1 : existing.getOccurrenceCount()) + 1)
                .set(EvalCandidateEntity::getUpdatedAt, LocalDateTime.now()));
        existing.setOccurrenceCount((existing.getOccurrenceCount() == null ? 1 : existing.getOccurrenceCount()) + 1);
        return existing;
    }

    public PageVO<EvalCandidateEntity> page(String status, Long kbId, int pageNo, int pageSize) {
        LambdaQueryWrapper<EvalCandidateEntity> q = new LambdaQueryWrapper<EvalCandidateEntity>().orderByDesc(EvalCandidateEntity::getCreatedAt);
        if (status != null && !status.isBlank()) q.eq(EvalCandidateEntity::getTriageStatus, status);
        if (kbId != null) q.eq(EvalCandidateEntity::getKbId, kbId);
        Page<EvalCandidateEntity> page = mapper.selectPage(new Page<>(pageNo, pageSize), q);
        return PageVO.of(pageNo, pageSize, page.getTotal(), page.getRecords());
    }

    public EvalCandidateEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public void triage(Long id, String status, Long reviewerId, String reason) {
        mapper.update(null, new LambdaUpdateWrapper<EvalCandidateEntity>().eq(EvalCandidateEntity::getId, id).set(EvalCandidateEntity::getTriageStatus, status).set(EvalCandidateEntity::getReviewerId, reviewerId).set(EvalCandidateEntity::getReviewReason, reason).set(EvalCandidateEntity::getReviewedAt, LocalDateTime.now()).set(EvalCandidateEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public void bindCase(Long id, Long datasetId, Long caseId) {
        mapper.update(null, new LambdaUpdateWrapper<EvalCandidateEntity>().eq(EvalCandidateEntity::getId, id).set(EvalCandidateEntity::getTriageStatus, "converted").set(EvalCandidateEntity::getEvalDatasetId, datasetId).set(EvalCandidateEntity::getEvalCaseId, caseId).set(EvalCandidateEntity::getUpdatedAt, LocalDateTime.now()));
    }
}
