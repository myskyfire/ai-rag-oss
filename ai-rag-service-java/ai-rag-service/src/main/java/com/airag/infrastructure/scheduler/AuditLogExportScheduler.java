package com.airag.infrastructure.scheduler;

import com.airag.application.audit.AuditLogExportUseCase;
import com.airag.domain.item.port.ObjectStorage;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 审计日志定时外发（知识中台蓝图「审计外发 + 合规报表」缺口补齐）。
 *
 * <p>与 {@link AuditLogRetentionScheduler}（保留期清扫，默认 90 天）配合：本组件每日把
 * 前一天的审计日志按低敏字段导出为 JSON，落到对象存储（S3 兼容，复用 {@link ObjectStorage}），
 * 供合规留档 / SIEM 拉取。这是链路外作业，不进任何请求链路。</p>
 *
 * <p>治理约束：
 * <ul>
 *   <li><b>默认关闭</b>——{@code rag.audit.export-scheduled.enabled=false}；外发涉及外部系统，
 *       是否启用、落到哪个 bucket/key 前缀由部署方决定，不默认改变行为；</li>
 *   <li>复用 {@link AuditLogExportUseCase} 的低敏字段与 {@code max-rows} 上限，不重复造轮子；</li>
 *   <li>对象存储未启用（{@code isEnabled()=false}）时跳过，不报错；</li>
 *   <li>失败只 WARN，下一轮按时间窗自然重试，绝不阻断业务；</li>
 *   <li>按昨天整天导出，避免与当天的留存清扫（03:35）竞争同一批数据。</li>
 * </ul>
 */
@Component
public class AuditLogExportScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogExportScheduler.class);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter KEY_DATE = DateTimeFormatter.ofPattern("yyyy/MM");

    private final AuditLogExportUseCase exportUseCase;
    private final ObjectStorage objectStorage;

    /** 是否启用定时外发，默认关闭。 */
    @Value("${rag.audit.export-scheduled.enabled:false}")
    private boolean enabled = false;

    /** 对象存储中的 key 前缀。 */
    @Value("${rag.audit.export-scheduled.key-prefix:audit-exports}")
    private String keyPrefix = "audit-exports";

    public AuditLogExportScheduler(AuditLogExportUseCase exportUseCase, ObjectStorage objectStorage) {
        this.exportUseCase = exportUseCase;
        this.objectStorage = objectStorage;
    }

    /** 每日定时外发；默认 04:00，错开留存清扫（03:35）。 */
    @Scheduled(cron = "${rag.audit.export-scheduled.cron:0 0 4 * * ?}")
    public void scheduledExport() {
        if (!enabled) {
            LOGGER.debug("【审计外发】定时外发未启用（rag.audit.export-scheduled.enabled=false）");
            return;
        }
        // 导出昨天整天：避免与当天清扫竞争，也保证一个自然日的审计记录完整
        exportOnce(LocalDate.now().minusDays(1));
    }

    /**
     * 执行一次外发（供定时调度与手动触发/单测使用）。
     *
     * @param day 要导出的自然日
     * @return 对象 key；未启用存储或失败返回 {@code null}
     */
    public String exportOnce(LocalDate day) {
        if (objectStorage == null || !objectStorage.isEnabled()) {
            LOGGER.debug("【审计外发】对象存储未启用，跳过外发 | day={}", day);
            return null;
        }
        String dayStr = day.format(DAY);
        String objectKey = keyPrefix + "/" + day.format(KEY_DATE) + "/audit-logs-" + dayStr + ".json";
        try {
            AuditLogExportUseCase.ExportResult result = exportUseCase.export(
                    null, null, null, null, null,
                    day.toString(), day.toString(), "json");
            objectStorage.putObject(objectKey, result.content().getBytes(StandardCharsets.UTF_8),
                    "application/json;charset=UTF-8");
            LOGGER.info("【审计外发】完成 | day={} | objectKey={}", day, objectKey);
            return objectKey;
        } catch (Exception e) {
            LOGGER.warn("【审计外发】失败，下轮按时间窗重试 | day={} | objectKey={} | reason={}",
                    day, objectKey, e.getMessage());
            return null;
        }
    }

    /** 仅测试使用：注入开关与前缀（绕开 @Value）。 */
    void setEnabledForTest(boolean enabled) {
        this.enabled = enabled;
    }

    void setKeyPrefixForTest(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public boolean isEnabled() {
        return enabled;
    }
}
