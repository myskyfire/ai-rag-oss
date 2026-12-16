package com.airag.domain.eval.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 添加评测用例命令。
 */
public class AddCaseCommand {

    @NotBlank(message = "问题不能为空")
    private String question;
    private String expectedAnswer;
    private String expectedDocIds;    // JSON 数组字符串
    private String expectedChunkIds;  // JSON 数组字符串
    private String evalMode;          // id / anchor，默认 id
    private String anchorJson;        // anchor 模式的 {expected,forbidden,scope} JSON
    private String difficulty;
    private String labelName;
    private String labelValue;

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getExpectedAnswer() { return expectedAnswer; }
    public void setExpectedAnswer(String expectedAnswer) { this.expectedAnswer = expectedAnswer; }
    public String getExpectedDocIds() { return expectedDocIds; }
    public void setExpectedDocIds(String expectedDocIds) { this.expectedDocIds = expectedDocIds; }
    public String getExpectedChunkIds() { return expectedChunkIds; }
    public void setExpectedChunkIds(String expectedChunkIds) { this.expectedChunkIds = expectedChunkIds; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
    public String getAnchorJson() { return anchorJson; }
    public void setAnchorJson(String anchorJson) { this.anchorJson = anchorJson; }
    public String getDifficulty() { return difficulty; }
    public void setDifficulty(String difficulty) { this.difficulty = difficulty; }
    public String getLabelName() { return labelName; }
    public void setLabelName(String labelName) { this.labelName = labelName; }
    public String getLabelValue() { return labelValue; }
    public void setLabelValue(String labelValue) { this.labelValue = labelValue; }
}
