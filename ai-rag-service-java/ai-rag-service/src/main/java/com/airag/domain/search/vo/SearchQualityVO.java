package com.airag.domain.search.vo;

import java.util.List;
import java.util.Map;

/**
 * 检索质量指标快照。
 *
 * <p>回答"检索是不是变差了"，而不只是"服务是不是活着"。
 * 口径见 {@code RAG企业级能力补齐实施方案拆解.md} 能力 4。</p>
 */
public class SearchQualityVO {

    /** 统计窗口起始（ISO-8601）。 */
    private String from;
    /** 统计窗口结束（ISO-8601）。 */
    private String to;
    /** 知识库 ID；为空表示全部可见知识库。 */
    private Long kbId;

    /** 参与统计的查询总数。 */
    private long totalSearches;
    /** 结果数为 0 的查询数。 */
    private long zeroResultSearches;
    /** zeroResultSearches / totalSearches，[0,1]。 */
    private double zeroResultRate;
    /** 有答案链路的查询中 groundingStatus=INSUFFICIENT 的数量。 */
    private long noAnswerSearches;
    /** noAnswerSearches / totalSearches，[0,1]；无问答流量时为 0。 */
    private double noAnswerRate;
    /** 平均响应耗时（毫秒）。 */
    private double avgLatencyMs;
    /** 平均最高融合分；无分数样本时为 null。 */
    private Double avgTopScore;

    /** 按检索模式分组的查询量，如 {"hybrid": 120, "vector": 30}。 */
    private Map<String, Long> searchModeDistribution;
    /** 召回来源分布，如 {"vector": 320, "keyword": 110}。 */
    private Map<String, Long> recallSourceDistribution;

    /** 采样说明：召回来源分布基于多少条样本统计。 */
    private long recallSourceSampleSize;

    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }
    public String getTo() { return to; }
    public void setTo(String to) { this.to = to; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public long getTotalSearches() { return totalSearches; }
    public void setTotalSearches(long totalSearches) { this.totalSearches = totalSearches; }
    public long getZeroResultSearches() { return zeroResultSearches; }
    public void setZeroResultSearches(long zeroResultSearches) { this.zeroResultSearches = zeroResultSearches; }
    public double getZeroResultRate() { return zeroResultRate; }
    public void setZeroResultRate(double zeroResultRate) { this.zeroResultRate = zeroResultRate; }
    public long getNoAnswerSearches() { return noAnswerSearches; }
    public void setNoAnswerSearches(long noAnswerSearches) { this.noAnswerSearches = noAnswerSearches; }
    public double getNoAnswerRate() { return noAnswerRate; }
    public void setNoAnswerRate(double noAnswerRate) { this.noAnswerRate = noAnswerRate; }
    public double getAvgLatencyMs() { return avgLatencyMs; }
    public void setAvgLatencyMs(double avgLatencyMs) { this.avgLatencyMs = avgLatencyMs; }
    public Double getAvgTopScore() { return avgTopScore; }
    public void setAvgTopScore(Double avgTopScore) { this.avgTopScore = avgTopScore; }
    public Map<String, Long> getSearchModeDistribution() { return searchModeDistribution; }
    public void setSearchModeDistribution(Map<String, Long> searchModeDistribution) { this.searchModeDistribution = searchModeDistribution; }
    public Map<String, Long> getRecallSourceDistribution() { return recallSourceDistribution; }
    public void setRecallSourceDistribution(Map<String, Long> recallSourceDistribution) { this.recallSourceDistribution = recallSourceDistribution; }
    public long getRecallSourceSampleSize() { return recallSourceSampleSize; }
    public void setRecallSourceSampleSize(long recallSourceSampleSize) { this.recallSourceSampleSize = recallSourceSampleSize; }
}
