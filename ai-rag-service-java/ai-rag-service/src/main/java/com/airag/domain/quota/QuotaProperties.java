package com.airag.domain.quota;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 配额默认值与全局开关。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 2「配额维度」表。</p>
 *
 * <p><b>默认关闭是硬性要求</b>（统一约束第 1 条）：新能力上线不能改变既有行为。
 * 关闭时 {@link QuotaService} 直接放行，链路与未接入配额时完全一致。</p>
 *
 * <p><b>默认 mode 用 WARN 而非 ENFORCE</b>：方案「风险」一节明确要求「先做软配额
 * （超限告警）再收紧为硬限，避免上线即阻断业务」。灰度观察一段时间、确认无大批量
 * 误伤后，再把 mode 改成 ENFORCE。</p>
 */
@Component
public class QuotaProperties {

    /**
     * 总开关，默认 false。关闭时所有维度不检查。
     *
     * <p>字段带初值是刻意的：{@code @Value} 只在 Spring 容器里生效，直接 {@code new}
     * 出来的实例会保留这里的初值。若只靠 {@code @Value} 的默认值，非容器场景下所有
     * 上限都会是 0，导致「配额瞬间全超」——这是最危险的失败方向。</p>
     */
    @Value("${rag.quota.enabled:false}")
    private boolean enabled = false;

    /** 未单独配置维度时的默认动作，默认 WARN。 */
    @Value("${rag.quota.default-mode:WARN}")
    private String defaultModeName = "WARN";

    /** 团队知识库数量上限。 */
    @Value("${rag.quota.team-kb-count-limit:50}")
    private long teamKbCountLimit = 50L;

    /** 单知识库文档数上限。 */
    @Value("${rag.quota.kb-item-count-limit:10000}")
    private long kbItemCountLimit = 10000L;

    /** 单知识库存储字节上限，默认 20GB。 */
    @Value("${rag.quota.kb-storage-bytes-limit:21474836480}")
    private long kbStorageBytesLimit = 21474836480L;

    /** 团队日上传次数上限。 */
    @Value("${rag.quota.team-daily-upload-limit:2000}")
    private long teamDailyUploadLimit = 2000L;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * 解析默认动作。配置成非法值时回退 WARN——配额配置写错不能导致上传被拒。
     */
    public QuotaPolicy.Mode getDefaultMode() {
        if (defaultModeName == null || defaultModeName.isBlank()) {
            return QuotaPolicy.Mode.WARN;
        }
        try {
            return QuotaPolicy.Mode.valueOf(defaultModeName.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return QuotaPolicy.Mode.WARN;
        }
    }

    public void setDefaultModeName(String defaultModeName) {
        this.defaultModeName = defaultModeName;
    }

    public long getTeamKbCountLimit() {
        return teamKbCountLimit;
    }

    public void setTeamKbCountLimit(long teamKbCountLimit) {
        this.teamKbCountLimit = teamKbCountLimit;
    }

    public long getKbItemCountLimit() {
        return kbItemCountLimit;
    }

    public void setKbItemCountLimit(long kbItemCountLimit) {
        this.kbItemCountLimit = kbItemCountLimit;
    }

    public long getKbStorageBytesLimit() {
        return kbStorageBytesLimit;
    }

    public void setKbStorageBytesLimit(long kbStorageBytesLimit) {
        this.kbStorageBytesLimit = kbStorageBytesLimit;
    }

    public long getTeamDailyUploadLimit() {
        return teamDailyUploadLimit;
    }

    public void setTeamDailyUploadLimit(long teamDailyUploadLimit) {
        this.teamDailyUploadLimit = teamDailyUploadLimit;
    }

    /**
     * 取某维度的默认上限。
     *
     * @param dimension 维度
     * @return 上限值；未知维度返回 {@link Long#MAX_VALUE}（等同于不限制）
     */
    public long limitOf(QuotaDimension dimension) {
        switch (dimension) {
            case TEAM_KB_COUNT:
                return teamKbCountLimit;
            case KB_ITEM_COUNT:
                return kbItemCountLimit;
            case KB_STORAGE_BYTES:
                return kbStorageBytesLimit;
            case TEAM_DAILY_UPLOAD_COUNT:
                return teamDailyUploadLimit;
            default:
                return Long.MAX_VALUE;
        }
    }

    /**
     * 导出为 Map，供「查询当前配额」接口返回。
     */
    public Map<String, Object> describeAll() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("enabled", enabled);
        map.put("defaultMode", getDefaultMode().name());
        for (QuotaDimension dimension : QuotaDimension.values()) {
            Map<String, Object> one = new LinkedHashMap<String, Object>();
            one.put("label", dimension.getLabel());
            one.put("scope", dimension.getScope().name());
            one.put("limit", limitOf(dimension));
            map.put(dimension.name(), one);
        }
        return map;
    }
}
