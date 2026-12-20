package com.airag.domain.quota;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 存储配额默认值与总开关。
 *
 * <p>只有一个维度：团队存储额度。中台为每个团队承担默认 10GB，超额需团队自行承担费用，
 * 故超额时硬拦截上传。平台管理员可为单个团队调整额度（付费扩容入口）。</p>
 *
 * <p><b>默认开启</b>：这是有实际成本约束的治理能力，与"知识库数/文档数"那类摆设不同。
 * 如需紧急放行（如统计口径异常期），可显式设 {@code rag.quota.enabled=false}。</p>
 */
@Component
public class QuotaProperties {

    /** 10GB 默认额度。 */
    public static final long DEFAULT_STORAGE_BYTES = 10L * 1024 * 1024 * 1024;

    /**
     * 总开关，默认开启。关闭时上传链路不做存储检查，链路与未接入配额时一致。
     *
     * <p>字段带初值是刻意的：{@code @Value} 只在 Spring 容器里生效，直接 {@code new}
     * 出来的实例（单测）会保留这里的初值，避免非容器场景下的行为漂移。</p>
     */
    @Value("${rag.quota.enabled:true}")
    private volatile boolean enabled = true;

    /** 未单独配置额度的团队使用的默认值，默认 10GB。 */
    @Value("${rag.quota.default-storage-bytes:10737418240}")
    private volatile long defaultStorageBytes = DEFAULT_STORAGE_BYTES;

    /** 用平台管理员配置覆盖运行时值（字段 volatile，保存后即生效）。 */
    public void applyOverrides(boolean enabled, long defaultStorageBytes) {
        this.enabled = enabled;
        this.defaultStorageBytes = defaultStorageBytes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getDefaultStorageBytes() {
        return defaultStorageBytes;
    }

    public void setDefaultStorageBytes(long defaultStorageBytes) {
        this.defaultStorageBytes = defaultStorageBytes;
    }

    /** 某维度的默认上限——当前只有存储维度，返回默认额度。 */
    public long limitOf(QuotaDimension dimension) {
        return dimension == QuotaDimension.TEAM_STORAGE_BYTES ? defaultStorageBytes : Long.MAX_VALUE;
    }

    /** 导出为 Map，供「查询当前配额」接口返回。 */
    public Map<String, Object> describeAll() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("enabled", enabled);
        map.put("defaultStorageBytes", defaultStorageBytes);
        return map;
    }
}
