package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.time.LocalDateTime;

@TableName("kb_prompt_assignment")
public class PromptAssignmentEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId, promptVersionId, priorVersionId, activatedBy;
    private String purpose, rolloutState;
    private Integer versionLock;
    private LocalDateTime activatedAt;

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

    public String getPurpose() {
        return purpose;
    }

    public void setPurpose(String v) {
        purpose = v;
    }

    public Long getPromptVersionId() {
        return promptVersionId;
    }

    public void setPromptVersionId(Long v) {
        promptVersionId = v;
    }

    public String getRolloutState() {
        return rolloutState;
    }

    public void setRolloutState(String v) {
        rolloutState = v;
    }

    public Long getPriorVersionId() {
        return priorVersionId;
    }

    public void setPriorVersionId(Long v) {
        priorVersionId = v;
    }

    public Integer getVersionLock() {
        return versionLock;
    }

    public void setVersionLock(Integer v) {
        versionLock = v;
    }

    public Long getActivatedBy() {
        return activatedBy;
    }

    public void setActivatedBy(Long v) {
        activatedBy = v;
    }

    public LocalDateTime getActivatedAt() {
        return activatedAt;
    }

    public void setActivatedAt(LocalDateTime v) {
        activatedAt = v;
    }
}
