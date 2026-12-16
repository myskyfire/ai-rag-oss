package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.AnswerDiagnosticSnapshotEntity;
import com.airag.infrastructure.entity.AnswerProvenanceEntity;
import com.airag.infrastructure.entity.AnswerProvenanceSourceEntity;
import com.airag.infrastructure.mapper.AnswerDiagnosticSnapshotMapper;
import com.airag.infrastructure.mapper.AnswerProvenanceMapper;
import com.airag.infrastructure.mapper.AnswerProvenanceSourceMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 问答证据溯源与诊断快照的旁路存储。 */
@Repository
public class AnswerProvenanceRepository {
    private final AnswerProvenanceMapper provenanceMapper;
    private final AnswerProvenanceSourceMapper sourceMapper;
    private final AnswerDiagnosticSnapshotMapper diagnosticMapper;

    public AnswerProvenanceRepository(AnswerProvenanceMapper provenanceMapper,
                                      AnswerProvenanceSourceMapper sourceMapper,
                                      AnswerDiagnosticSnapshotMapper diagnosticMapper) {
        this.provenanceMapper = provenanceMapper;
        this.sourceMapper = sourceMapper;
        this.diagnosticMapper = diagnosticMapper;
    }
    public void save(AnswerProvenanceEntity provenance, List<AnswerProvenanceSourceEntity> sources,
                     AnswerDiagnosticSnapshotEntity diagnostic) {
        provenanceMapper.insert(provenance);
        for (AnswerProvenanceSourceEntity source : sources) {
            source.setProvenanceId(provenance.getId());
            sourceMapper.insert(source);
        }
        diagnostic.setProvenanceId(provenance.getId());
        diagnosticMapper.insert(diagnostic);
    }
    public AnswerProvenanceEntity findByQueryLogId(Long queryLogId) {
        return provenanceMapper.selectOne(new LambdaQueryWrapper<AnswerProvenanceEntity>()
            .eq(AnswerProvenanceEntity::getQueryLogId, queryLogId).last("limit 1"));
    }
    public List<AnswerProvenanceSourceEntity> findSources(Long provenanceId) {
        return sourceMapper.selectList(new LambdaQueryWrapper<AnswerProvenanceSourceEntity>()
            .eq(AnswerProvenanceSourceEntity::getProvenanceId, provenanceId)
            .orderByAsc(AnswerProvenanceSourceEntity::getRankNo));
    }
    public AnswerDiagnosticSnapshotEntity findDiagnosticByQueryLogId(Long queryLogId) {
        return diagnosticMapper.selectOne(new LambdaQueryWrapper<AnswerDiagnosticSnapshotEntity>()
            .eq(AnswerDiagnosticSnapshotEntity::getQueryLogId, queryLogId).last("limit 1"));
    }
}
