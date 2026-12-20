package com.airag.domain.quota;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额策略：存储维度上的上限值。
 *
 * <p>中台为业务方提供存储但不无限买单——超额即硬拦截（不再有 WARN 软限，
 * 那只会让超额无人承担）。平台管理员可为单个团队调整额度作为付费扩容入口。</p>
 */
public class QuotaPolicy {

    private final QuotaDimension dimension;
    private final long limit;

    public QuotaPolicy(QuotaDimension dimension, long limit) {
        this.dimension = dimension;
        this.limit = limit;
    }

    public QuotaDimension getDimension() {
        return dimension;
    }

    public long getLimit() {
        return limit;
    }

    /** 判断加上本次增量后是否超限。 */
    public boolean isExceeded(long currentUsage, long delta) {
        return currentUsage + delta > limit;
    }

    /** 构造响应体里回显给调用方的用量快照。 */
    public Map<String, Object> describe(long currentUsage, long delta) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("dimension", dimension.name());
        map.put("label", dimension.getLabel());
        map.put("limit", limit);
        map.put("current", currentUsage);
        map.put("requested", delta);
        return map;
    }
}
