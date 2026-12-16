package com.airag.domain.quota;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额策略：某一维度上的上限值与超限动作。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 2。
 * 方案要求「先做软配额（超限告警）再收紧为硬限」，故 {@link Mode} 是策略的一部分。</p>
 *
 * <p>策略来源优先级：知识库 {@code ext_attrs.quota} 覆盖 &gt; 全局配置默认值。
 * 未配置的维度用 {@link QuotaDefaults} 的默认值，保证「不配置也能跑」。</p>
 */
public class QuotaPolicy {

    /** 超限动作。 */
    public enum Mode {
        /** 硬限：直接拒绝本次操作。 */
        ENFORCE,
        /** 软限：放行但记录告警日志，用于上线初期观察是否会误伤。 */
        WARN,
        /** 关闭：该维度不检查。 */
        OFF
    }

    private final QuotaDimension dimension;
    private final long limit;
    private final Mode mode;

    public QuotaPolicy(QuotaDimension dimension, long limit, Mode mode) {
        this.dimension = dimension;
        this.limit = limit;
        this.mode = mode == null ? Mode.WARN : mode;
    }

    public QuotaDimension getDimension() {
        return dimension;
    }

    public long getLimit() {
        return limit;
    }

    public Mode getMode() {
        return mode;
    }

    public boolean isEnabled() {
        return mode != Mode.OFF;
    }

    /**
     * 判断加上本次增量后是否超限。
     *
     * @param currentUsage 当前用量
     * @param delta        本次操作的增量（上传 1 个文档就是 1；字节维度传文件字节数）
     * @return {@code true} 表示超限
     */
    public boolean isExceeded(long currentUsage, long delta) {
        return currentUsage + delta > limit;
    }

    /**
     * 构造响应体里回显给调用方的用量快照。
     *
     * <p>方案验收标准 1 要求「返回明确错误码 + 当前用量/上限」，故这里直接用
     * {@code Boxed} 而不是自建 VO——字段少，用 Map 反而让错误响应更好扩展。</p>
     */
    public Map<String, Object> describe(long currentUsage, long delta) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("dimension", dimension.name());
        map.put("label", dimension.getLabel());
        map.put("limit", limit);
        map.put("current", currentUsage);
        map.put("requested", delta);
        map.put("mode", mode.name());
        return map;
    }
}
