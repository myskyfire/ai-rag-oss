package com.airag.domain.eval.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 创建评测数据集命令。
 */
public class CreateDatasetCommand {

    @NotBlank(message = "数据集名称不能为空")
    private String datasetName;
    private String description;
    private Long kbId;

    public String getDatasetName() { return datasetName; }
    public void setDatasetName(String datasetName) { this.datasetName = datasetName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
}
