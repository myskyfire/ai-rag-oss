package com.airag.domain.eval.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 评测质量门禁评估器测试（能力 6：report-only 扩展为 blocking）。
 *
 * <p>核心关注点：<b>blocking 字段是调用方的唯一判定依据</b>，
 * 它必须在所有路径上都被正确填出，且只在 verdict=fail 时为 true。</p>
 */
class EvalGateEvaluatorTest {

    private final EvalGateEvaluator evaluator = new EvalGateEvaluator();

    // ── 既有行为（report-only）必须完全不变 ──

    @Test
    @DisplayName("全部阈值达标：verdict=pass，不阻断")
    void shouldPassWhenAllAbsoluteThresholdsMet() {
        String metrics = "{\"recall@5\":0.9,\"mrr\":0.8,\"total_cases\":50}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7,\"mrr\":0.6},\"minSampleSize\":10}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, true);

        assertEquals("pass", report.get("verdict"));
        assertEquals(Boolean.FALSE, report.get("blocking"));
        assertTrue(((List<?>) report.get("violations")).isEmpty());
    }

    @Test
    @DisplayName("report-only 下未达标：verdict=report_only，不阻断")
    void shouldReportOnlyWhenThresholdsMissedUnderReportOnly() {
        String metrics = "{\"recall@5\":0.4,\"mrr\":0.5,\"total_cases\":50}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7,\"mrr\":0.6}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, true);

        assertEquals("report_only", report.get("verdict"));
        assertEquals(Boolean.FALSE, report.get("blocking"), "report-only 绝不能阻断");
        assertEquals(2, ((List<?>) report.get("violations")).size());
    }

    @Test
    @DisplayName("blocking 模式下未达标：verdict=fail，应阻断")
    void shouldFailWhenThresholdsMissedUnderBlockingMode() {
        String metrics = "{\"recall@5\":0.4,\"total_cases\":50}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, false);

        assertEquals("fail", report.get("verdict"));
        assertEquals(Boolean.TRUE, report.get("blocking"));
    }

    // ── 新增：blocking 语义 ──

    @Test
    @DisplayName("blocking 模式下全部达标：仍为 pass，不阻断")
    void blockingModeStillPassesWhenThresholdsMet() {
        String metrics = "{\"recall@5\":0.9,\"total_cases\":50}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, false);

        assertEquals("pass", report.get("verdict"));
        assertEquals(Boolean.FALSE, report.get("blocking"));
    }

    @Test
    @DisplayName("policy_json 里的 reportOnly 键不再生效，以入参为准")
    void policyJsonReportOnlyKeyIsIgnored() {
        String metrics = "{\"recall@5\":0.1,\"total_cases\":50}";
        // JSON 里写 reportOnly=true，但显式传 blocking 模式
        String policy = "{\"reportOnly\":true,\"thresholds\":{\"recall@5\":0.7}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, false);

        assertEquals("fail", report.get("verdict"),
                "reportOnly 的唯一来源应是 kb_eval_gate.report_only 列，JSON 里的同名键必须失效");
        assertEquals(Boolean.TRUE, report.get("blocking"));
    }

    @Test
    @DisplayName("无门禁策略：verdict=report_only，不阻断")
    void noPolicyNeverBlocks() {
        Map<String, Object> report = evaluator.evaluate("{\"recall@5\":0.9}", null, null, false);

        assertEquals("report_only", report.get("verdict"));
        assertEquals(Boolean.FALSE, report.get("blocking"));
        assertEquals(0, report.get("violationCount"));
    }

    @Test
    @DisplayName("无指标：verdict=report_only，不阻断")
    void noMetricsNeverBlocks() {
        Map<String, Object> report = evaluator.evaluate(null, "{\"thresholds\":{\"recall@5\":0.7}}", null, false);

        assertEquals("report_only", report.get("verdict"));
        assertEquals(Boolean.FALSE, report.get("blocking"));
    }

    @Test
    @DisplayName("样本不足：blocking 模式下也阻断")
    void insufficientSampleBlocks() {
        String metrics = "{\"recall@5\":0.9,\"total_cases\":3}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7},\"minSampleSize\":10}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null, false);

        assertEquals("fail", report.get("verdict"));
        assertEquals(Boolean.TRUE, report.get("blocking"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> violations = (List<Map<String, Object>>) report.get("violations");
        assertTrue(violations.stream().anyMatch(v -> "min_sample".equals(v.get("type"))));
    }

    @Test
    @DisplayName("相对退化：带 degradation 与 maxAllowedDegradation 明细")
    void detectsRelativeRegression() {
        String metrics = "{\"recall@5\":0.5,\"total_cases\":50}";
        String baseline = "{\"recall@5\":0.8,\"total_cases\":50}";
        String policy = "{\"relativeRegression\":{\"recall@5\":0.1}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, baseline, false);

        assertEquals("fail", report.get("verdict"));
        assertEquals(Boolean.TRUE, report.get("blocking"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> violations = (List<Map<String, Object>>) report.get("violations");
        Map<String, Object> v = violations.stream()
                .filter(x -> "relative_regression".equals(x.get("type")))
                .findFirst().orElseThrow(IllegalStateException::new);
        // 方案验收标准 1：报告能指出是哪个指标退化
        assertEquals("recall@5", v.get("metric"));
        assertTrue(v.containsKey("degradation"));
        assertTrue(v.containsKey("maxAllowedDegradation"));
    }

    @Test
    @DisplayName("旧三参重载保持 report-only 语义（向后兼容）")
    void legacyOverloadStaysReportOnly() {
        String metrics = "{\"recall@5\":0.1,\"total_cases\":50}";
        String policy = "{\"thresholds\":{\"recall@5\":0.7}}";

        Map<String, Object> report = evaluator.evaluate(metrics, policy, null);

        assertEquals("report_only", report.get("verdict"));
        assertFalse((Boolean) report.get("blocking"));
    }

    @Test
    @DisplayName("报告始终包含 blocking 与 violationCount，便于脚本直接消费")
    void reportAlwaysCarriesCiFriendlyFields() {
        Map<String, Object> report = evaluator.evaluate(
                "{\"recall@5\":0.9,\"total_cases\":50}",
                "{\"thresholds\":{\"recall@5\":0.7}}", null, false);

        assertTrue(report.containsKey("blocking"));
        assertTrue(report.containsKey("violationCount"));
        assertTrue(report.containsKey("reportOnly"));
        assertEquals(0, report.get("violationCount"));
    }
}
