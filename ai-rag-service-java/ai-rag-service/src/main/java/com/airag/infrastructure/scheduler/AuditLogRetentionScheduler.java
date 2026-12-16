package com.airag.infrastructure.scheduler;

import com.airag.infrastructure.repository.AuditLogRepository;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * G7 审计日志保留期清扫（对标 WeKnora audit_log_retention.go）。
 *
 * <p>每日按 {@code rag.audit.retention-days}（默认 90）删除过期审计记录；
 * {@code retention-days=0} 禁用清扫。分批删除（每批 {@code batch-size} 条）防长事务，
 * 单批失败只 WARN，下一轮按时间窗重新扫描自然重试，绝不阻断任何业务链路。</p>
 *
 * <p>审计表 {@code idx_audit_log_created_at} 索引已存在（V1.19.0），无需新增 DDL。</p>
 */
@Component
public class AuditLogRetentionScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogRetentionScheduler.class);

    private final AuditLogRepository auditLogRepository;

    @Value("${rag.audit.retention-days:90}")
    private int retentionDays;

    @Value("${rag.audit.retention-batch-size:500}")
    private int batchSize;

    public AuditLogRetentionScheduler(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    /** 每日定时清扫；具体时刻由配置决定（默认 03:35，错开保留期任务的 03:30）。 */
    @Scheduled(cron = "${rag.audit.retention-cron:0 35 3 * * ?}")
    public void scheduledPurge() {
        purge();
    }

    /** 执行一次清扫，返回本轮删除总条数（供单测与手动触发使用）。 */
    public int purge() {
        int days = retentionDays;
        if (days <= 0) {
            LOGGER.debug("【审计保留期】retention-days<=0，清扫已禁用");
            return 0;
        }
        int size = Math.max(1, batchSize);
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        int total = 0;
        try {
            while (true) {
                int deleted = auditLogRepository.deleteBefore(cutoff, size);
                if (deleted <= 0) {
                    break;
                }
                total += deleted;
                if (deleted < size) {
                    break;
                }
            }
            if (total > 0) {
                LOGGER.info("【审计保留期】本轮清扫完成 | retentionDays={} | deleted={}", days, total);
            }
        } catch (Exception e) {
            LOGGER.warn("【审计保留期】清扫失败，下轮按时间窗重试 | cutoff={} | reason={}",
                    cutoff, e.getMessage());
        }
        return total;
    }

    /** 仅测试使用：注入 retentionDays（绕开 @Value）。 */
    void setRetentionDaysForTest(int days) {
        this.retentionDays = days;
    }

    void setBatchSizeForTest(int size) {
        this.batchSize = size;
    }

    public int getRetentionDays() {
        return retentionDays;
    }
}
