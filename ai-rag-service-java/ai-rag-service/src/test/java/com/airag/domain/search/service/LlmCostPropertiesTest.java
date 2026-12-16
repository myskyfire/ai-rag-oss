package com.airag.domain.search.service;

import com.airag.domain.search.service.LlmCostProperties.ModelPrice;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * LLM 成本治理：单价配置与成本估算单元测试。
 */
class LlmCostPropertiesTest {

    private LlmCostProperties propsWithPrices() {
        LlmCostProperties props = new LlmCostProperties();
        ModelPrice def = new ModelPrice();
        def.setInputPricePer1k(0.002);
        def.setOutputPricePer1k(0.006);
        props.setDefaultPrice(def);
        ModelPrice gpt4 = new ModelPrice();
        gpt4.setInputPricePer1k(0.015);
        gpt4.setOutputPricePer1k(0.060);
        props.setModels(Map.of("gpt-4o", gpt4));
        return props;
    }

    @Test
    void 按模型单价估算成本() {
        LlmCostProperties props = propsWithPrices();
        // 1000 input * 0.015 + 500 output * 0.060 = 0.015 + 0.030 = 0.045
        BigDecimal cost = props.estimateCost("gpt-4o", 1000L, 500L);
        assertEquals(0, cost.compareTo(BigDecimal.valueOf(0.045)));
    }

    @Test
    void 未配置模型走兜底单价() {
        LlmCostProperties props = propsWithPrices();
        // 2000 input * 0.002 + 1000 output * 0.006 = 0.004 + 0.006 = 0.010
        BigDecimal cost = props.estimateCost("unknown-model", 2000L, 1000L);
        assertEquals(0, cost.compareTo(BigDecimal.valueOf(0.010)));
    }

    @Test
    void 兜底单价未配置时返回null仅记token() {
        LlmCostProperties props = new LlmCostProperties();
        assertNull(props.estimateCost("any", 100L, 100L));
    }

    @Test
    void 零token成本为零() {
        LlmCostProperties props = propsWithPrices();
        assertEquals(0, props.estimateCost("gpt-4o", 0L, 0L).compareTo(BigDecimal.ZERO));
    }
}
