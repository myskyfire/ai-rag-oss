package com.airag.domain.eval.vo;

/**
 * 评测用例标签视图。
 */
public class EvalCaseLabelVO {

    private Long id;
    private Long caseId;
    private String labelName;
    private String labelValue;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public String getLabelName() { return labelName; }
    public void setLabelName(String labelName) { this.labelName = labelName; }
    public String getLabelValue() { return labelValue; }
    public void setLabelValue(String labelValue) { this.labelValue = labelValue; }
}
