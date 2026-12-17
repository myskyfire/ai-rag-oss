package com.airag.domain.review;

import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本比对探针：把「同库同名其他版本文档」暴露成
 * {@link DocumentPreScanService.VersionProbe}。
 *
 * <p>零 token：只查 kb_item 元数据，不调用模型。LIKE 预筛在 SQL 侧完成，
 * Java 侧用与预审扫描器一致的规则精确比对「剥离版本号后的基础标题」。</p>
 *
 * <p>只报告、不阻断：命中仅产出 warning finding，由确认卡交用户判断。</p>
 */
@Component
public class ItemVersionProbe implements DocumentPreScanService.VersionProbe {

    // 与 DocumentPreScanService 保持同一套规则：仅认显式 v/version 前缀或独立小数点版本，
    // 不误伤 E2E / ISO9001 / abcd1234 等标题内数字。group1=前缀版本，group2=独立小数点版本。
    private static final Pattern VERSION_PATTERN = Pattern.compile(
        "(?:v|version)\\s*(\\d+(?:\\.\\d+)*)\\s*版?|(?<![\\w.])(\\d+(?:\\.\\d+){1,3})\\s*版?(?![\\w.])",
        Pattern.CASE_INSENSITIVE);

    private final KnowledgeItemRepository knowledgeItemRepository;

    public ItemVersionProbe(KnowledgeItemRepository knowledgeItemRepository) {
        this.knowledgeItemRepository = knowledgeItemRepository;
    }

    @Override
    public List<Map<String, Object>> findOtherVersions(String rawTitle, String baseTitle, Long kbId) {
        if (baseTitle == null || baseTitle.isBlank() || kbId == null) {
            return List.of();
        }
        // LIKE 预筛必须用「原始标题剥掉版本号」的结果，保留原始分隔符/字符；
        // 归一化 baseTitle 会把 -_() 等替换成空格，拿去 LIKE 会查不到库里的原标题。
        String likeKeyword = stripVersionPreserving(rawTitle);
        if (likeKeyword == null || likeKeyword.isBlank()) {
            likeKeyword = baseTitle;
        }
        var page = knowledgeItemRepository.selectPageByFilter(
            kbId, null, null, null, null, null, likeKeyword, 1, 50);
        if (page == null || page.getRecords() == null) {
            return List.of();
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (KnowledgeItemEntity entity : page.getRecords()) {
            String existingBase = normalizeBaseTitle(entity.getTitle());
            if (existingBase == null || !baseTitle.equalsIgnoreCase(existingBase)) {
                continue;
            }
            Map<String, Object> hit = new LinkedHashMap<>();
            hit.put("itemId", entity.getId());
            hit.put("title", entity.getTitle());
            hit.put("version", extractVersion(entity.getTitle()));
            results.add(hit);
            if (results.size() >= 5) {
                break;
            }
        }
        return results;
    }

    /** 只剥离版本号、保留原始字符与分隔符，用于 SQL LIKE 预筛。 */
    private static String stripVersionPreserving(String title) {
        if (title == null) {
            return null;
        }
        return VERSION_PATTERN.matcher(title).replaceAll(" ").trim();
    }

    /** 剥离版本号得到基础标题；无版本号时退回原标题（便于与无版本老文档比对）。 */
    private static String normalizeBaseTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String base = VERSION_PATTERN.matcher(title).replaceAll(" ")
            .replaceAll("[\\s\\-_()（）\\[\\]【】]+", " ").trim();
        return base.isBlank() ? title.trim() : base;
    }

    private static String extractVersion(String title) {
        if (title == null) {
            return null;
        }
        Matcher m = VERSION_PATTERN.matcher(title);
        String found = null;
        while (m.find()) {
            String candidate = (m.group(1) != null) ? m.group(1) : m.group(2);
            if (candidate != null) {
                found = candidate;
            }
        }
        return found;
    }
}
