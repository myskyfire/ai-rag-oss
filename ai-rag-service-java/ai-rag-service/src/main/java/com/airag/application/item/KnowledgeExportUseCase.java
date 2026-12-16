package com.airag.application.item;

import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结构化数据导出（P1-8）。
 *
 * <p>补齐此前"仅前端拼 Markdown + Blob 下载、无后端结构化导出"的缺口：
 * 按 KB 导出文档条目或 FAQ 为 JSON / CSV，字段结构化、可二次处理。</p>
 *
 * <p>安全与治理：
 * <ul>
 *   <li>KB 范围先经 {@link SearchPermissionFilterService} 收敛到当前用户可见范围，
 *       指定不可见 kbId 直接拒绝，杜绝越权导出；</li>
 *   <li>只导出未删除条目；条数上限 {@code rag.export.max-rows} 防一次拖库；</li>
 *   <li>导出内容不含 API Key、密文等敏感字段，只含业务元数据与文本。</li>
 * </ul>
 */
@Component
public class KnowledgeExportUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeExportUseCase.class);

    @Value("${rag.export.max-rows:10000}")
    private int maxRows = 10000;

    private final KnowledgeItemRepository itemRepository;
    private final FaqRepository faqRepository;
    private final SearchPermissionFilterService permissionFilterService;

    public KnowledgeExportUseCase(KnowledgeItemRepository itemRepository,
                                  FaqRepository faqRepository,
                                  SearchPermissionFilterService permissionFilterService) {
        this.itemRepository = itemRepository;
        this.faqRepository = faqRepository;
        this.permissionFilterService = permissionFilterService;
    }

    public enum Category { ITEM, FAQ }
    public enum Format { JSON, CSV }

    /** 导出结果：文件名 + 内容 + MIME。 */
    public record ExportResult(String fileName, String content, String mimeType) {}

    public ExportResult export(Long kbId, String categoryCode, String formatCode) {
        Category category = parseCategory(categoryCode);
        Format format = parseFormat(formatCode);
        requireKbAccessible(kbId);

        List<Map<String, Object>> rows = category == Category.ITEM
                ? exportItems(kbId) : exportFaqs(kbId);
        if (rows.size() > maxRows) {
            rows = rows.subList(0, maxRows);
            LOGGER.warn("【导出】命中行数超上限，已截断 | kbId={} | category={} | max={}", kbId, category, maxRows);
        }

        String content = format == Format.JSON
                ? JSONUtil.toJsonStr(rows)
                : toCsv(rows, category);
        String mime = format == Format.JSON ? "application/json;charset=UTF-8" : "text/csv;charset=UTF-8";
        String name = "kb-" + kbId + "-" + category.name().toLowerCase() + "." + format.name().toLowerCase();
        LOGGER.info("【导出】完成 | kbId={} | category={} | format={} | rows={}", kbId, category, format, rows.size());
        return new ExportResult(name, content, mime);
    }

    private List<Map<String, Object>> exportItems(Long kbId) {
        List<KnowledgeItemEntity> items = itemRepository.findItemsByKbId(kbId);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (items == null) return rows;
        for (KnowledgeItemEntity item : items) {
            if (item.getIsDeleted() != null && item.getIsDeleted() == 1) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.getId());
            row.put("kbId", item.getKbId());
            row.put("title", item.getTitle());
            row.put("knowledgeType", item.getKnowledgeType());
            row.put("sourceType", item.getSourceType() == null ? null : item.getSourceType().name());
            row.put("sourceRef", item.getSourceRef());
            row.put("visibilityScope", item.getVisibilityScope());
            row.put("status", item.getStatus());
            row.put("reviewStatus", item.getReviewStatus());
            row.put("lifecycleState", item.getLifecycleState());
            row.put("currentVersion", item.getCurrentVersion());
            row.put("effectiveVersion", item.getEffectiveVersion());
            row.put("summary", item.getSummary());
            row.put("ownerId", item.getOwnerId());
            row.put("createdAt", item.getCreatedAt() == null ? null : item.getCreatedAt().toString());
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> exportFaqs(Long kbId) {
        List<FaqEntity> faqs = faqRepository.listByKbId(kbId, null, null);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (faqs == null) return rows;
        for (FaqEntity faq : faqs) {
            if (faq.getIsDeleted() != null && faq.getIsDeleted() == 1) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", faq.getId());
            row.put("kbId", faq.getKbId());
            row.put("question", faq.getQuestion());
            row.put("questionAlias", faq.getQuestionAlias());
            row.put("negativeQuestions", faq.getNegativeQuestions());
            row.put("answer", faq.getAnswer());
            row.put("answerSteps", faq.getAnswerSteps());
            row.put("faqCategory", faq.getFaqCategory());
            row.put("productLine", faq.getProductLine());
            row.put("reviewStatus", faq.getReviewStatus());
            row.put("status", faq.getStatus());
            row.put("sourceUrl", faq.getSourceUrl());
            row.put("versionNo", faq.getVersionNo());
            rows.add(row);
        }
        return rows;
    }

    private void requireKbAccessible(Long kbId) {
        if (kbId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId is required");
        }
        SearchPermissionFilter filter = permissionFilterService.buildSearchFilter();
        if (filter.isAdmin()) return;
        List<Long> authorized = permissionFilterService.resolveAuthorizedKbIds(filter, List.of(kbId));
        if (authorized == null || !authorized.contains(kbId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权访问该知识库");
        }
    }

    private static Category parseCategory(String code) {
        if ("faq".equalsIgnoreCase(code)) return Category.FAQ;
        if ("item".equalsIgnoreCase(code) || code == null || code.isBlank()) return Category.ITEM;
        throw new BizException(ErrorCodes.BAD_REQUEST, "category 仅支持 item / faq");
    }

    private static Format parseFormat(String code) {
        if ("csv".equalsIgnoreCase(code)) return Format.CSV;
        if ("json".equalsIgnoreCase(code) || code == null || code.isBlank()) return Format.JSON;
        throw new BizException(ErrorCodes.BAD_REQUEST, "format 仅支持 json / csv");
    }

    /** CSV 序列化：按 category 固定列顺序，字段内逗号/引号/换行做标准转义。 */
    private static String toCsv(List<Map<String, Object>> rows, Category category) {
        String[] columns = category == Category.ITEM
                ? new String[]{"id", "kbId", "title", "knowledgeType", "sourceType", "sourceRef",
                    "visibilityScope", "status", "reviewStatus", "lifecycleState", "currentVersion",
                    "effectiveVersion", "summary", "ownerId", "createdAt"}
                : new String[]{"id", "kbId", "question", "questionAlias", "negativeQuestions", "answer",
                    "answerSteps", "faqCategory", "productLine", "reviewStatus", "status", "sourceUrl", "versionNo"};
        StringBuilder sb = new StringBuilder();
        sb.append(String.join(",", columns)).append('\n');
        for (Map<String, Object> row : rows) {
            for (int i = 0; i < columns.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(escapeCsv(row.get(columns[i])));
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
