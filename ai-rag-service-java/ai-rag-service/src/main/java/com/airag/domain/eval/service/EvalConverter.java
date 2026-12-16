package com.airag.domain.eval.service;

import com.airag.domain.eval.vo.EvalCaseLabelVO;
import com.airag.domain.eval.vo.EvalCaseVO;
import com.airag.domain.eval.vo.EvalDatasetVO;
import com.airag.domain.eval.vo.EvalResultVO;
import com.airag.domain.eval.vo.EvalTaskVO;
import com.airag.infrastructure.entity.EvalCaseEntity;
import com.airag.infrastructure.entity.EvalCaseLabelEntity;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.entity.EvalResultEntity;
import com.airag.infrastructure.entity.EvalTaskEntity;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Eval Entity → VO 转换工具。
 * Repository 返回 Entity，领域层负责映射。
 */
public final class EvalConverter {

    private EvalConverter() {
    }

    /**
     * Entity → EvalDatasetVO。
     */
    public static EvalDatasetVO toDatasetVO(EvalDatasetEntity entity) {
        if (entity == null) {
            return null;
        }
        EvalDatasetVO vo = new EvalDatasetVO();
        vo.setId(entity.getId());
        vo.setDatasetName(entity.getDatasetName());
        vo.setDescription(entity.getDescription());
        vo.setKbId(entity.getKbId());
        vo.setSourceType(entity.getSourceType());
        vo.setGoldSource(entity.getGoldSource());
        vo.setEvalMode(entity.getEvalMode());
        vo.setCaseCount(entity.getCaseCount());
        vo.setCreatedBy(entity.getCreatedBy());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        return vo;
    }

    /**
     * Entity → EvalCaseVO（含标签列表）。
     */
    public static EvalCaseVO toCaseVO(EvalCaseEntity entity, List<EvalCaseLabelEntity> labels) {
        if (entity == null) {
            return null;
        }
        EvalCaseVO vo = new EvalCaseVO();
        vo.setId(entity.getId());
        vo.setDatasetId(entity.getDatasetId());
        vo.setQuestion(entity.getQuestion());
        vo.setExpectedAnswer(entity.getExpectedAnswer());
        vo.setExpectedDocIds(entity.getExpectedDocIds());
        vo.setExpectedChunkIds(entity.getExpectedChunkIds());
        vo.setEvalMode(entity.getEvalMode());
        vo.setAnchorJson(entity.getAnchorJson());
        vo.setCaseKey(entity.getCaseKey());
        vo.setSourceQueryLogId(entity.getSourceQueryLogId());
        vo.setDifficulty(entity.getDifficulty());
        vo.setSortOrder(entity.getSortOrder());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        if (labels != null) {
            vo.setLabels(labels.stream().map(EvalConverter::toLabelVO).collect(Collectors.toList()));
        }
        return vo;
    }

    /**
     * Entity → EvalCaseLabelVO。
     */
    public static EvalCaseLabelVO toLabelVO(EvalCaseLabelEntity entity) {
        if (entity == null) {
            return null;
        }
        EvalCaseLabelVO vo = new EvalCaseLabelVO();
        vo.setId(entity.getId());
        vo.setCaseId(entity.getCaseId());
        vo.setLabelName(entity.getLabelName());
        vo.setLabelValue(entity.getLabelValue());
        return vo;
    }

    /**
     * Entity → EvalTaskVO。
     */
    public static EvalTaskVO toTaskVO(EvalTaskEntity entity) {
        if (entity == null) {
            return null;
        }
        EvalTaskVO vo = new EvalTaskVO();
        vo.setId(entity.getId());
        vo.setTaskCode(entity.getTaskCode());
        vo.setDatasetId(entity.getDatasetId());
        vo.setKbId(entity.getKbId());
        vo.setTaskStatus(entity.getTaskStatus());
        vo.setEvalConfig(entity.getEvalConfig());
        vo.setTotalCases(entity.getTotalCases());
        vo.setCompletedCases(entity.getCompletedCases());
        vo.setMetricSummary(entity.getMetricSummary());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setEvalMode(entity.getEvalMode());
        vo.setSnapshotJson(entity.getSnapshotJson());
        vo.setRubricVersion(entity.getRubricVersion());
        vo.setProvenanceChecksum(entity.getProvenanceChecksum());
        vo.setGateStatus(entity.getGateStatus());
        vo.setGateReportJson(entity.getGateReportJson());
        vo.setStartedAt(entity.getStartedAt());
        vo.setFinishedAt(entity.getFinishedAt());
        vo.setCreatedBy(entity.getCreatedBy());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        return vo;
    }

    /**
     * Entity → EvalResultVO。
     */
    public static EvalResultVO toResultVO(EvalResultEntity entity) {
        if (entity == null) {
            return null;
        }
        EvalResultVO vo = new EvalResultVO();
        vo.setId(entity.getId());
        vo.setTaskId(entity.getTaskId());
        vo.setCaseId(entity.getCaseId());
        vo.setRank(entity.getRank());
        vo.setScore(entity.getScore());
        vo.setRecallAtK(entity.getRecallAtK());
        vo.setMrr(entity.getMrr());
        vo.setNdcgAtK(entity.getNdcgAtK());
        vo.setRecalledDocIds(entity.getRecalledDocIds());
        vo.setRecalledChunkIds(entity.getRecalledChunkIds());
        vo.setLatencyMs(entity.getLatencyMs());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setAnswerText(entity.getAnswerText());
        vo.setCitations(entity.getCitations());
        vo.setTokenCount(entity.getTokenCount());
        vo.setCost(entity.getCost());
        vo.setFailureType(entity.getFailureType());
        vo.setAnswerMetricsJson(entity.getAnswerMetricsJson());
        vo.setCreatedAt(entity.getCreatedAt());
        return vo;
    }
}
