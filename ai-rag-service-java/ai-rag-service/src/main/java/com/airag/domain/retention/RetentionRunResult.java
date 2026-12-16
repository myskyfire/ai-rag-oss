package com.airag.domain.retention;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单次保留期任务的执行结果（能力 3）。
 *
 * <p>为什么需要一个显式的结果对象：归档/清理是<b>不可逆或难逆</b>的操作，
 * 上线灰度期间最想知道的是「这一轮到底动了多少条、为什么动」。只打日志不够——
 * 日志散在多行、无法被监控采集，也无法通过接口直接查询。</p>
 */
public class RetentionRunResult {

    /** 扫描到的候选条目数。 */
    private int scanned;

    /** 实际归档数。 */
    private int archived;

    /** 实际置为待清理数。 */
    private int pendingPurged;

    /** 实际物理清理数。 */
    private int purged;

    /** 跳过数（未配置保留期、状态已被并发修改、任务已存在等）。 */
    private int skipped;

    /** 失败数。 */
    private int failed;

    public int getScanned() {
        return scanned;
    }

    public int getArchived() {
        return archived;
    }

    public int getPendingPurged() {
        return pendingPurged;
    }

    public int getPurged() {
        return purged;
    }

    public int getSkipped() {
        return skipped;
    }

    public int getFailed() {
        return failed;
    }

    public void incrementScanned() {
        this.scanned++;
    }

    public void incrementArchived() {
        this.archived++;
    }

    public void incrementPendingPurged() {
        this.pendingPurged++;
    }

    public void incrementPurged() {
        this.purged++;
    }

    public void incrementSkipped() {
        this.skipped++;
    }

    public void incrementFailed() {
        this.failed++;
    }

    /** 本轮是否有任何实际动作，用于「无事发生就不打日志」。 */
    public boolean hasAction() {
        return archived > 0 || pendingPurged > 0 || purged > 0 || failed > 0;
    }

    public Map<String, Object> describe() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("scanned", scanned);
        map.put("archived", archived);
        map.put("pendingPurged", pendingPurged);
        map.put("purged", purged);
        map.put("skipped", skipped);
        map.put("failed", failed);
        return map;
    }

    @Override
    public String toString() {
        return "scanned=" + scanned + ", archived=" + archived
                + ", pendingPurged=" + pendingPurged + ", purged=" + purged
                + ", skipped=" + skipped + ", failed=" + failed;
    }
}
