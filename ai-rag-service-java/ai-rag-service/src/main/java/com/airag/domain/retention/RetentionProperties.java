package com.airag.domain.retention;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 保留期与归档策略配置（能力 3）。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 3「策略设计」表。</p>
 *
 * <p><b>默认关闭是硬性要求</b>（统一约束第 1 条）。关闭时 {@link RetentionService}
 * 的所有方法直接返回、不查库不改数据，链路与未接入本能力时完全一致。</p>
 *
 * <p><b>字段带默认初值是刻意的</b>——理由同 {@code QuotaProperties}：{@code @Value}
 * 只在 Spring 容器内生效，直接 {@code new} 出来的实例（单测、非托管场景）若字段为 0，
 * 会让「保留 0 天」变成立刻清理全库，这是最危险的失败方向。</p>
 */
@Component
public class RetentionProperties {

    /** 总开关，默认 false。 */
    @Value("${rag.retention.enabled:false}")
    private boolean enabled = false;

    /**
     * 自动归档开关，默认 false。
     *
     * <p>与总开关分开：归档会改变检索可见性，清理会真删数据，两者风险等级不同，
     * 必须能独立灰度。可以先只开清理（对已软删数据生效），再开归档。</p>
     */
    @Value("${rag.retention.archive-enabled:false}")
    private boolean archiveEnabled = false;

    /**
     * 自动清理开关，默认 false。
     *
     * <p>清理是<b>不可逆</b>操作（物理删除索引副本 + 文件），比归档危险得多。
     * 即使总开关打开，只要这个开关没开，清理任务也只会统计不动手。</p>
     */
    @Value("${rag.retention.purge-enabled:false}")
    private boolean purgeEnabled = false;

    /**
     * 归档判定的新鲜度阈值，默认 0.2（与检索侧 {@code DEFAULT_STALE_THRESHOLD} 对齐）。
     *
     * <p>取这个数的理由：检索接口已经用它在 {@code staleness} 里把结果标成 STALE，
     * 归档策略沿用同一个阈值，业务侧看到的口径才是统一的——「检索提示已过时」
     * 和「被自动归档」是同一个判定标准。</p>
     */
    @Value("${rag.retention.stale-threshold:0.2}")
    private double staleThreshold = 0.2D;

    /**
     * 连续多少个自然日判定为 STALE 才归档，默认 30 天。
     *
     * <p>不直接「一次判定就归档」：新鲜度是连续衰减的，只要降到阈值以下就归档，
     * 等于让一个刚过线的文档立刻消失。给足 N 天缓冲期，让用户有机会更新内容。</p>
     */
    @Value("${rag.retention.archive-after-stale-days:30}")
    private int archiveAfterStaleDays = 30;

    /** 每日归档/清理的单次处理上限，默认 500，避免一次性拉爆数据库。 */
    @Value("${rag.retention.batch-size:500}")
    private int batchSize = 500;

    /**
     * 物理清理的宽限期（天），默认 7 天。
     *
     * <p>方案「回收站」策略要求「软删除后保留 N 天可恢复」。进入
     * {@code pending_purge} 后要等满这个天数才真正清理副本。</p>
     */
    @Value("${rag.retention.purge-grace-days:7}")
    private int purgeGraceDays = 7;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isArchiveEnabled() {
        return archiveEnabled;
    }

    public void setArchiveEnabled(boolean archiveEnabled) {
        this.archiveEnabled = archiveEnabled;
    }

    public boolean isPurgeEnabled() {
        return purgeEnabled;
    }

    public void setPurgeEnabled(boolean purgeEnabled) {
        this.purgeEnabled = purgeEnabled;
    }

    public double getStaleThreshold() {
        return staleThreshold;
    }

    public void setStaleThreshold(double staleThreshold) {
        this.staleThreshold = staleThreshold;
    }

    public int getArchiveAfterStaleDays() {
        return archiveAfterStaleDays;
    }

    public void setArchiveAfterStaleDays(int archiveAfterStaleDays) {
        this.archiveAfterStaleDays = archiveAfterStaleDays;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getPurgeGraceDays() {
        return purgeGraceDays;
    }

    public void setPurgeGraceDays(int purgeGraceDays) {
        this.purgeGraceDays = purgeGraceDays;
    }

    /**
     * 导出为 Map，供「查询保留期策略」接口返回。
     */
    public Map<String, Object> describeAll() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("enabled", enabled);
        map.put("archiveEnabled", archiveEnabled);
        map.put("purgeEnabled", purgeEnabled);
        map.put("staleThreshold", staleThreshold);
        map.put("archiveAfterStaleDays", archiveAfterStaleDays);
        map.put("batchSize", batchSize);
        map.put("purgeGraceDays", purgeGraceDays);
        return map;
    }
}
