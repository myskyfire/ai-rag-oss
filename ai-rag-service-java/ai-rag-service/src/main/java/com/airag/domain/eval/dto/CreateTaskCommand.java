package com.airag.domain.eval.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 创建评测任务命令。
 */
public class CreateTaskCommand {

    @NotNull(message = "数据集ID不能为空")
    private Long datasetId;
    private Long kbId;              // 评测目标知识库ID
    private String evalConfig;      // JSON 字符串：检索参数覆盖
    private String evalMode;        // retrieval_only / answer_quality，默认 retrieval_only

    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getEvalConfig() { return evalConfig; }
    public void setEvalConfig(String evalConfig) { this.evalConfig = evalConfig; }
    public String getEvalMode() { return evalMode; }
    public void setEvalMode(String evalMode) { this.evalMode = evalMode; }
}
