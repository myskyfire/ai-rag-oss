package com.airag.domain.eval.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 一键导入官方基准集（gold-portable）命令。
 *
 * <p>数据来自 eval-kit 的 gold-portable.json（124 条语义锚点用例），
 * 导入后数据集 sourceType=gold、evalMode=anchor，用例以语义锚点匹配而非物理 ID。</p>
 */
public class ImportGoldCommand {

    @NotBlank(message = "数据集名称不能为空")
    private String datasetName;
    private Long kbId;
    private String description;

    public String getDatasetName() { return datasetName; }
    public void setDatasetName(String datasetName) { this.datasetName = datasetName; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
}
