package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("kb_eval_candidate")
public class EvalCandidateEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private String candidateType;
    private Long queryLogId;
    private Long feedbackId;
    private Long provenanceId;
    private String questionFingerprint;
    private String reasonCode;
    private String reasonJson;
    private String suggestedDocIds;
    private String suggestedChunkIds;
    private String triageStatus;
    private Long reviewerId;
    private String reviewReason;
    private Long evalDatasetId;
    private Long evalCaseId;
    private String dedupeKey;
    private Integer occurrenceCount;
    private LocalDateTime createdAt;
    private LocalDateTime reviewedAt;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long v) {
        id = v;
    }

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long v) {
        kbId = v;
    }

    public String getCandidateType() {
        return candidateType;
    }

    public void setCandidateType(String v) {
        candidateType = v;
    }

    public Long getQueryLogId() {
        return queryLogId;
    }

    public void setQueryLogId(Long v) {
        queryLogId = v;
    }

    public Long getFeedbackId() {
        return feedbackId;
    }

    public void setFeedbackId(Long v) {
        feedbackId = v;
    }

    public Long getProvenanceId() {
        return provenanceId;
    }

    public void setProvenanceId(Long v) {
        provenanceId = v;
    }

    public String getQuestionFingerprint() {
        return questionFingerprint;
    }

    public void setQuestionFingerprint(String v) {
        questionFingerprint = v;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String v) {
        reasonCode = v;
    }

    public String getReasonJson() {
        return reasonJson;
    }

    public void setReasonJson(String v) {
        reasonJson = v;
    }

    public String getSuggestedDocIds() {
        return suggestedDocIds;
    }

    public void setSuggestedDocIds(String v) {
        suggestedDocIds = v;
    }

    public String getSuggestedChunkIds() {
        return suggestedChunkIds;
    }

    public void setSuggestedChunkIds(String v) {
        suggestedChunkIds = v;
    }

    public String getTriageStatus() {
        return triageStatus;
    }

    public void setTriageStatus(String v) {
        triageStatus = v;
    }

    public Long getReviewerId() {
        return reviewerId;
    }

    public void setReviewerId(Long v) {
        reviewerId = v;
    }

    public String getReviewReason() {
        return reviewReason;
    }

    public void setReviewReason(String v) {
        reviewReason = v;
    }

    public Long getEvalDatasetId() {
        return evalDatasetId;
    }

    public void setEvalDatasetId(Long v) {
        evalDatasetId = v;
    }

    public Long getEvalCaseId() {
        return evalCaseId;
    }

    public void setEvalCaseId(Long v) {
        evalCaseId = v;
    }

    public String getDedupeKey() {
        return dedupeKey;
    }

    public void setDedupeKey(String v) {
        dedupeKey = v;
    }

    public Integer getOccurrenceCount() {
        return occurrenceCount;
    }

    public void setOccurrenceCount(Integer v) {
        occurrenceCount = v;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime v) {
        createdAt = v;
    }

    public LocalDateTime getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(LocalDateTime v) {
        reviewedAt = v;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime v) {
        updatedAt = v;
    }
}
