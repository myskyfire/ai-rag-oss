package com.airag.domain.eval.dto;

/**
 * 从查询日志批量导入用例的命令。
 */
public class ImportFromLogsCommand {

    private Long datasetId;
    private Long kbId;
    private String queryType;       // search/recommend/similar
    private String dateStart;       // 可选，日期范围过滤
    private String dateEnd;
    private Integer maxCases;       // 最大导入数量，默认 100
    private Integer minResultCount; // 最少结果数，低于该值的查询不纳入

    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getQueryType() { return queryType; }
    public void setQueryType(String queryType) { this.queryType = queryType; }
    public String getDateStart() { return dateStart; }
    public void setDateStart(String dateStart) { this.dateStart = dateStart; }
    public String getDateEnd() { return dateEnd; }
    public void setDateEnd(String dateEnd) { this.dateEnd = dateEnd; }
    public Integer getMaxCases() { return maxCases; }
    public void setMaxCases(Integer maxCases) { this.maxCases = maxCases; }
    public Integer getMinResultCount() { return minResultCount; }
    public void setMinResultCount(Integer minResultCount) { this.minResultCount = minResultCount; }

    // ---- 前端契约别名：前端传 limit/startTime/endTime，兼容映射到后端字段 ----
    public void setLimit(Integer limit) { this.maxCases = limit; }
    public Integer getLimit() { return maxCases; }
    public void setStartTime(String startTime) { this.dateStart = startTime; }
    public String getStartTime() { return dateStart; }
    public void setEndTime(String endTime) { this.dateEnd = endTime; }
    public String getEndTime() { return dateEnd; }
}
