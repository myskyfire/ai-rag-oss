package com.airag.domain.eval.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 评测质量门禁评估器。
 *
 * <p>把 Python 回传的受控聚合指标（{@code kb_eval_task.metric_summary}）与知识库门禁
 * 策略（{@code kb_eval_gate.policy_json}）比对，产出 verdict + 明细 violation。</p>
 *
 * <p>绝对阈值与最小样本采用「低于即违规」的严格语义；相对退化阈值在存在基线时生效。</p>
 *
 * <p><b>report-only 与 blocking 的区别只在 verdict 取值</b>：
 * {@code report_only} 表示「有违规但不阻断」，{@code fail} 表示「有违规且阻断」。
 * 调用方（CI 脚本 / 发布流程）只需判断 {@code verdict == "fail"} 即应当阻断。
 * 把判定与动作分离，是为了让同一个评估器既能服务「线上回调只记录」，
 * 也能服务「CI 里必须阻断」两种场景，不必维护两套阈值逻辑。</p>
 *
 * <p>指标键沿用 Python {@code metrics.compute_aggregate_metrics} 的蛇形命名。</p>
 */
@Component
public class EvalGateEvaluator {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvalGateEvaluator.class);

    /**
     * 评估门禁（report-only 模式，向后兼容旧调用方）。
     *
     * <p>保留此重载是为了不破坏已有调用与测试。新代码应使用
     * {@link #evaluate(String, String, String, boolean)}，显式传入阻断开关。</p>
     *
     * @param metricSummaryJson   任务聚合指标 JSON（可为空）
     * @param policyJson          门禁策略 JSON（可为空）
     * @param baselineSummaryJson 基线聚合指标 JSON（可为空，仅相对阈值需要）
     * @return 门禁报告 map
     */
    public Map<String, Object> evaluate(String metricSummaryJson, String policyJson, String baselineSummaryJson) {
        return evaluate(metricSummaryJson, policyJson, baselineSummaryJson, true);
    }

    /**
     * 评估门禁。
     *
     * @param metricSummaryJson   任务聚合指标 JSON（可为空）
     * @param policyJson          门禁策略 JSON（可为空）
     * @param baselineSummaryJson 基线聚合指标 JSON（可为空，仅相对阈值需要）
     * @param reportOnly          true=只报告不阻断（verdict 为 {@code report_only}）；
     *                            false=阻断模式（verdict 为 {@code fail}）
     * @return 门禁报告 map，{@code verdict} 取值为 pass / report_only / fail
     */
    public Map<String, Object> evaluate(String metricSummaryJson, String policyJson,
                                        String baselineSummaryJson, boolean reportOnly) {
        JSONObject policy = parse(policyJson);
        if (policy == null || policy.isEmpty()) {
            return report("report_only", "无门禁策略，仅报告", List.of(), reportOnly);
        }
        JSONObject metrics = parse(metricSummaryJson);
        if (metrics == null || metrics.isEmpty()) {
            return report("report_only", "无聚合指标，跳过评估", List.of(), reportOnly);
        }
        JSONObject baseline = parse(baselineSummaryJson);

        List<Map<String, Object>> violations = new ArrayList<>();
        checkAbsoluteThresholds(metrics, policy, violations);
        checkMinSample(metrics, policy, violations);
        checkRelativeRegression(metrics, baseline, policy, violations);

        String verdict = violations.isEmpty() ? "pass" : (reportOnly ? "report_only" : "fail");
        String reason = violations.isEmpty()
                ? "所有门禁阈值均达标"
                : ("未达标 " + violations.size() + " 项（" + (reportOnly ? "report-only，不阻断" : "阻断") + "）");
        return report(verdict, reason, violations, reportOnly);
    }


    private void checkAbsoluteThresholds(JSONObject metrics, JSONObject policy, List<Map<String, Object>> violations) {
        JSONObject thresholds = policy.getJSONObject("thresholds");
        if (thresholds == null) {
            return;
        }
        for (String key : thresholds.keySet()) {
            Double threshold = thresholds.getDouble(key);
            if (threshold == null) {
                continue;
            }
            Double actual = metrics.getDouble(key);
            if (actual == null) {
                continue;
            }
            if (actual < threshold) {
                violations.add(violation(key, actual, threshold, "absolute"));
            }
        }
    }

    private void checkMinSample(JSONObject metrics, JSONObject policy, List<Map<String, Object>> violations) {
        Integer minSample = policy.getInt("minSampleSize");
        if (minSample == null || minSample <= 0) {
            return;
        }
        int total = metrics.getInt("total_cases", 0);
        if (total < minSample) {
            violations.add(violation("total_cases", (double) total, (double) minSample, "min_sample"));
        }
    }

    private void checkRelativeRegression(JSONObject metrics, JSONObject baseline, JSONObject policy,
                                         List<Map<String, Object>> violations) {
        JSONObject relative = policy.getJSONObject("relativeRegression");
        if (relative == null || baseline == null || baseline.isEmpty()) {
            return;
        }
        for (String key : relative.keySet()) {
            Double maxDegradation = relative.getDouble(key);
            if (maxDegradation == null) {
                continue;
            }
            Double current = metrics.getDouble(key);
            Double base = baseline.getDouble(key);
            if (current == null || base == null || base == 0.0) {
                continue;
            }
            double degradation = (base - current) / base;
            if (degradation > maxDegradation) {
                Map<String, Object> v = violation(key, current, base, "relative_regression");
                v.put("degradation", degradation);
                v.put("maxAllowedDegradation", maxDegradation);
                violations.add(v);
            }
        }
    }

    private Map<String, Object> violation(String metric, Double actual, Double expected, String type) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("metric", metric);
        v.put("actual", actual);
        v.put("expected", expected);
        v.put("type", type);
        return v;
    }

    /**
     * 组装门禁报告。
     *
     * <p>{@code blocking} 是给调用方的<b>唯一判定字段</b>：CI 脚本只需
     * {@code if .blocking == true then exit 1}，不必理解 verdict 的三种取值语义。
     * 这样即使将来新增 verdict 取值，脚本也不需要改。</p>
     */
    private Map<String, Object> report(String verdict, String reason,
                                       List<Map<String, Object>> violations, boolean reportOnly) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("verdict", verdict);
        report.put("reason", reason);
        report.put("violations", violations);
        report.put("reportOnly", reportOnly);
        // 阻断判定：只有 fail 才阻断。pass 与 report_only 都不阻断
        report.put("blocking", "fail".equals(verdict));
        report.put("violationCount", violations.size());
        return report;
    }

    private JSONObject parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(json);
        } catch (Exception e) {
            LOGGER.warn("【门禁】解析 JSON 失败，按空处理 | error={}", e.getClass().getSimpleName());
            return null;
        }
    }
}
