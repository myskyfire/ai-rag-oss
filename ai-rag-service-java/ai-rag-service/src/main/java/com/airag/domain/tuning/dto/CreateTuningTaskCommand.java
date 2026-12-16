package com.airag.domain.tuning.dto;

/**
 * 创建参数微调任务命令。
 */
public class CreateTuningTaskCommand {

    /** 评测数据集 ID（用例来源） */
    private Long datasetId;
    /** 目标知识库 ID（可选，缺省取数据集绑定 KB） */
    private Long kbId;
    /** 参数搜索空间 JSON：{"top_k":{"type":"int","low":5,"high":30},"search_mode":{"type":"categorical","choices":["hybrid","vector"]}} */
    private String searchSpace;
    /** 搜索试验次数（默认 10，1-100） */
    private Integer nTrials;

    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSearchSpace() { return searchSpace; }
    public void setSearchSpace(String searchSpace) { this.searchSpace = searchSpace; }
    public Integer getNTrials() { return nTrials; }
    public void setNTrials(Integer nTrials) { this.nTrials = nTrials; }
}
