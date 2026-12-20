package com.airag.application.audit;

import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 操作审计日志合规导出（知识中台蓝图「审计留存与导出」缺口补齐）。
 *
 * <p>审计留存（G7 {@code AuditLogRetentionScheduler}）此前已落地，但审计数据只可分页查询、
 * 不可导出，无法满足合规留档/外发 SIEM 的硬要求。本组件补齐导出能力。</p>
 *
 * <p>安全与治理（对齐 {@code KnowledgeExportUseCase}）：
 * <ul>
 *   <li>调用方已由 {@code AuditLogController} 做管理员鉴权；本层只处理数据与序列化；</li>
 *   <li>只导出 {@link AuditLogEntity} 的低敏字段——实体层已约束不落正文/凭据/异常栈；</li>
 *   <li>条数硬上限 {@code rag.audit.export.max-rows}（默认 10000）防一次拖库；</li>
 *   <li>支持与分页查询一致的过滤条件 + 可选时间窗，便于按合规周期导出。</li>
 * </ul>
 */
@Component
public class AuditLogExportUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogExportUseCase.class);

    /** 审计导出固定列顺序（低敏字段，与列表可见字段一致）。 */
    private static final String[] COLUMNS = {
            "id", "traceId", "actorUserId", "actorRole", "teamId", "systemId", "externalUserId",
            "onBehalfOf", "action", "resourceType", "resourceId", "targetKbId", "method", "path",
            "routeTemplate", "statusCode", "success", "outcome", "ip", "latencyMs", "createdAt"
    };

    @Value("${rag.audit.export.max-rows:10000}")
    private int maxRows = 10000;

    private final AuditLogRepository auditLogRepository;

    public AuditLogExportUseCase(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public enum Format { JSON, CSV }

    /** 导出结果：文件名 + 内容 + MIME。 */
    public record ExportResult(String fileName, String content, String mimeType) {}

    /**
     * 导出审计日志。
     *
     * @param from / {@code to} 可选，格式 {@code yyyy-MM-dd} 或 {@code yyyy-MM-ddTHH:mm:ss}；
     *             日期形式时 from 取当天 00:00:00、to 取当天 23:59:59
     */
    public ExportResult export(String resourceType, String action, Long kbId,
                               Long actorUserId, String actorRole,
                               String from, String to, String formatCode) {
        Format format = parseFormat(formatCode);
        LocalDateTime fromTime = parseBoundary(from, true);
        LocalDateTime toTime = parseBoundary(to, false);

        int limit = Math.max(1, maxRows);
        List<AuditLogEntity> logs = auditLogRepository.findForExport(
                resourceType, action, kbId, actorUserId, actorRole, fromTime, toTime, limit);

        List<Map<String, Object>> rows = new ArrayList<>();
        if (logs != null) {
            for (AuditLogEntity log : logs) {
                rows.add(toRow(log));
            }
        }
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            LOGGER.warn("【审计导出】命中行数超上限，已截断 | max={}", limit);
        }

        String content = format == Format.JSON ? JSONUtil.toJsonStr(rows) : toCsv(rows);
        String mime = format == Format.JSON ? "application/json;charset=UTF-8" : "text/csv;charset=UTF-8";
        String name = "audit-logs-" + java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "." + format.name().toLowerCase();
        // UTF-8 BOM：让 Excel 直接正确打开中文 CSV
        if (format == Format.CSV) {
            content = "\uFEFF" + content;
        }
        LOGGER.info("【审计导出】完成 | format={} | rows={}", format, rows.size());
        return new ExportResult(name, content, mime);
    }

    /** 实体 → 低敏行（固定列顺序，null 安全）。 */
    private static Map<String, Object> toRow(AuditLogEntity log) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", log.getId());
        row.put("traceId", log.getTraceId());
        row.put("actorUserId", log.getActorUserId());
        row.put("actorRole", log.getActorRole());
        row.put("teamId", log.getTeamId());
        row.put("systemId", log.getSystemId());
        row.put("externalUserId", log.getExternalUserId());
        row.put("onBehalfOf", log.getOnBehalfOf());
        row.put("action", log.getAction());
        row.put("resourceType", log.getResourceType());
        row.put("resourceId", log.getResourceId());
        row.put("targetKbId", log.getTargetKbId());
        row.put("method", log.getMethod());
        row.put("path", log.getPath());
        row.put("routeTemplate", log.getRouteTemplate());
        row.put("statusCode", log.getStatusCode());
        row.put("success", log.getSuccess());
        row.put("outcome", log.getOutcome());
        row.put("ip", log.getIp());
        row.put("latencyMs", log.getLatencyMs());
        row.put("createdAt", log.getCreatedAt() == null ? null : log.getCreatedAt().toString());
        return row;
    }

    private static Format parseFormat(String code) {
        if ("csv".equalsIgnoreCase(code)) return Format.CSV;
        if ("json".equalsIgnoreCase(code) || code == null || code.isBlank()) return Format.JSON;
        throw new BizException(ErrorCodes.BAD_REQUEST, "format 仅支持 json / csv");
    }

    /** 时间边界解析：全日期补首/末时刻；非法输入直接拒绝，避免导出条件被静默忽略。 */
    private static LocalDateTime parseBoundary(String value, boolean startOfDay) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        try {
            if (v.length() == 10) {
                LocalDate d = LocalDate.parse(v);
                return startOfDay ? d.atStartOfDay() : d.atTime(LocalTime.MAX);
            }
            return LocalDateTime.parse(v);
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "时间格式应为 yyyy-MM-dd 或 yyyy-MM-ddTHH:mm:ss");
        }
    }

    /** CSV 序列化：固定列顺序，字段内逗号/引号/换行标准转义。 */
    private static String toCsv(List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.join(",", COLUMNS)).append('\n');
        for (Map<String, Object> row : rows) {
            for (int i = 0; i < COLUMNS.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(escapeCsv(row.get(COLUMNS[i])));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String escapeCsv(Object value) {
        if (value == null) return "";
        String s = String.valueOf(value).replace("\r\n", "\n").replace('\r', '\n');
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
