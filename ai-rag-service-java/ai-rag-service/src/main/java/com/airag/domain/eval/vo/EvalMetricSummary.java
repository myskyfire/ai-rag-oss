package com.airag.domain.eval.vo;

import java.util.Map;

/**
 * 评测指标汇总视图。
 */
public class EvalMetricSummary {

    private Double recallAt5;
    private Double recallAt10;
    private Double mrr;
    private Double ndcgAt5;
    private Double ndcgAt10;
    private Double zeroResultRate;
    private Integer totalCases;
    private Integer completedCases;
    private Map<String, Double> recallBySource; // 按召回来源（vector/bm25/entity/tag）的 recall 贡献

    public Double getRecallAt5() { return recallAt5; }
    public void setRecallAt5(Double recallAt5) { this.recallAt5 = recallAt5; }
    public Double getRecallAt10() { return recallAt10; }
    public void setRecallAt10(Double recallAt10) { this.recallAt10 = recallAt10; }
    public Double getMrr() { return mrr; }
    public void setMrr(Double mrr) { this.mrr = mrr; }
    public Double getNdcgAt5() { return ndcgAt5; }
    public void setNdcgAt5(Double ndcgAt5) { this.ndcgAt5 = ndcgAt5; }
    public Double getNdcgAt10() { return ndcgAt10; }
    public void setNdcgAt10(Double ndcgAt10) { this.ndcgAt10 = ndcgAt10; }
    public Double getZeroResultRate() { return zeroResultRate; }
    public void setZeroResultRate(Double zeroResultRate) { this.zeroResultRate = zeroResultRate; }
    public Integer getTotalCases() { return totalCases; }
    public void setTotalCases(Integer totalCases) { this.totalCases = totalCases; }
    public Integer getCompletedCases() { return completedCases; }
    public void setCompletedCases(Integer completedCases) { this.completedCases = completedCases; }
    public Map<String, Double> getRecallBySource() { return recallBySource; }
    public void setRecallBySource(Map<String, Double> recallBySource) { this.recallBySource = recallBySource; }
}
