package com.airag.domain.model.dto;

/**
 * 模型连接测试结果 DTO。
 *
 * <p>封装一次连通性测试的完整结果，供 ModelController 返回给前端。
 * 包含成功状态、人类可读消息、延迟和 Embedding 维度等结构化信息。</p>
 *
 * @author Copilot
 * @since 2026-07-31
 */
public class ModelConnectionTestResult {

    private boolean success;
    private String message;
    private Long latencyMs;
    private Integer dimensionReturned;
    /** 模型配置中填写的期望向量维度（仅 Embedding 测试返回）。 */
    private Integer dimensionExpected;
    /** 实际返回维度是否与填写维度不一致。 */
    private Boolean dimensionMismatch;

    public ModelConnectionTestResult() {
    }

    public ModelConnectionTestResult(boolean success, String message, Long latencyMs, Integer dimensionReturned) {
        this.success = success;
        this.message = message;
        this.latencyMs = latencyMs;
        this.dimensionReturned = dimensionReturned;
    }

    /** 连接成功 */
    public static ModelConnectionTestResult ok(String message, Long latencyMs) {
        return new ModelConnectionTestResult(true, message, latencyMs, null);
    }

    /** 连接成功（含向量维度信息） */
    public static ModelConnectionTestResult ok(String message, Long latencyMs, Integer dimensionReturned) {
        return new ModelConnectionTestResult(true, message, latencyMs, dimensionReturned);
    }

    /** 连接失败 */
    public static ModelConnectionTestResult fail(String message) {
        return new ModelConnectionTestResult(false, message, null, null);
    }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Long getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Long latencyMs) { this.latencyMs = latencyMs; }

    public Integer getDimensionReturned() { return dimensionReturned; }
    public void setDimensionReturned(Integer dimensionReturned) { this.dimensionReturned = dimensionReturned; }

    public Integer getDimensionExpected() { return dimensionExpected; }
    public void setDimensionExpected(Integer dimensionExpected) { this.dimensionExpected = dimensionExpected; }

    public Boolean getDimensionMismatch() { return dimensionMismatch; }
    public void setDimensionMismatch(Boolean dimensionMismatch) { this.dimensionMismatch = dimensionMismatch; }

    /**
     * 对比模型配置维度与连通性测试实际返回维度。
     * 仅当两者都存在且不相等时标记 mismatch，并在结果消息中追加告警，便于页面直接提示。
     */
    public ModelConnectionTestResult checkDimension(Integer expected) {
        this.dimensionExpected = expected;
        boolean mismatch = expected != null && dimensionReturned != null && !expected.equals(dimensionReturned);
        this.dimensionMismatch = mismatch;
        if (mismatch && message != null && !message.contains("与配置维度不一致")) {
            this.message = message + "（注意：实际返回维度 " + dimensionReturned
                    + " 与配置维度 " + expected + " 不一致，请核对 defaultDimension）";
        }
        return this;
    }
}
