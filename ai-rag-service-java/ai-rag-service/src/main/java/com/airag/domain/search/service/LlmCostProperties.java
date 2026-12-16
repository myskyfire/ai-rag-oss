package com.airag.domain.search.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * LLM 成本单价配置（LLM 成本治理）。
 *
 * <p>usage（token 数）来自 Spring AI ChatResponse.metadata.usage，
 * 成本 = promptTokens/1000 × inputPrice + completionTokens/1000 × outputPrice。</p>
 *
 * <p>配置示例（application.properties）：</p>
 * <pre>
 * rag.cost.default.input-price-per-1k=0.002
 * rag.cost.default.output-price-per-1k=0.006
 * rag.cost.models.gpt-4o.input-price-per-1k=0.015
 * rag.cost.models.gpt-4o.output-price-per-1k=0.060
 * </pre>
 *
 * <p>未配置单价的模型按 default 估算；default 也未配置时 cost 为 null（仅记 token）。</p>
 */
@Component
@ConfigurationProperties(prefix = "rag.cost")
public class LlmCostProperties {

    /** 模型单价（元 / 1k tokens） */
    public static class ModelPrice {
        /** 输入单价（元/1k tokens） */
        private double inputPricePer1k;
        /** 输出单价（元/1k tokens） */
        private double outputPricePer1k;

        public double getInputPricePer1k() { return inputPricePer1k; }
        public void setInputPricePer1k(double inputPricePer1k) { this.inputPricePer1k = inputPricePer1k; }
        public double getOutputPricePer1k() { return outputPricePer1k; }
        public void setOutputPricePer1k(double outputPricePer1k) { this.outputPricePer1k = outputPricePer1k; }
    }

    /** 兜底单价（模型未配置时使用；input/output 均为 0 视为未配置，不估算成本） */
    private ModelPrice defaultPrice = new ModelPrice();
    /** 按模型编码配置的单价，优先于兜底 */
    private Map<String, ModelPrice> models = new LinkedHashMap<>();

    public ModelPrice getDefaultPrice() { return defaultPrice; }
    public void setDefaultPrice(ModelPrice defaultPrice) { this.defaultPrice = defaultPrice; }
    public Map<String, ModelPrice> getModels() { return models; }
    public void setModels(Map<String, ModelPrice> models) { this.models = models; }

    /**
     * 估算一次调用的成本（元）。
     *
     * @param modelCode 模型编码（可为 null，走兜底单价）
     * @param promptTokens 输入 token 数
     * @param completionTokens 输出 token 数
     * @return 成本估算；单价未配置时返回 null（仅记 token，不估算）
     */
    public BigDecimal estimateCost(String modelCode, long promptTokens, long completionTokens) {
        ModelPrice price = modelCode != null ? models.get(modelCode) : null;
        if (price == null) {
            price = defaultPrice;
        }
        if (price.getInputPricePer1k() <= 0d && price.getOutputPricePer1k() <= 0d) {
            return null;
        }
        double cost = promptTokens / 1000d * price.getInputPricePer1k()
            + completionTokens / 1000d * price.getOutputPricePer1k();
        return BigDecimal.valueOf(cost).setScale(6, RoundingMode.HALF_UP);
    }
}
