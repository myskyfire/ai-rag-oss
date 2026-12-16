package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.EvalCaseLabelEntity;
import com.airag.infrastructure.mapper.EvalCaseLabelMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 评测用例标签数据访问层。
 */
@Repository
public class EvalCaseLabelRepository {

    private final EvalCaseLabelMapper evalCaseLabelMapper;

    public EvalCaseLabelRepository(EvalCaseLabelMapper evalCaseLabelMapper) {
        this.evalCaseLabelMapper = evalCaseLabelMapper;
    }

    public List<EvalCaseLabelEntity> findByCaseId(Long caseId) {
        return evalCaseLabelMapper.selectList(
            new LambdaQueryWrapper<EvalCaseLabelEntity>()
                .eq(EvalCaseLabelEntity::getCaseId, caseId));
    }

    public void insert(EvalCaseLabelEntity entity) {
        evalCaseLabelMapper.insert(entity);
    }

    public void deleteById(Long id) {
        evalCaseLabelMapper.deleteById(id);
    }

    public void deleteByCaseId(Long caseId) {
        evalCaseLabelMapper.delete(
            new LambdaQueryWrapper<EvalCaseLabelEntity>()
                .eq(EvalCaseLabelEntity::getCaseId, caseId));
    }
}
