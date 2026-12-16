package com.airag.application.tag;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.KbTagEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KbTagRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 标签集合管理用例（元数据体系方案 §5.4）。
 *
 * <p>标签字典存 kb_tag（ID/颜色/描述/排序）；标签使用计数从 kb_item.ext_attrs.tags 聚合。
 * 二者合并给 UI 管理页与 API/MCP ragListTags：注册过的标签带稳定 ID，
 * 历史自由录入但未注册的标签以 docCount 形式保留可见。</p>
 */
@Component
public class TagUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(TagUseCase.class);

    private final KbTagRepository tagRepository;
    private final KnowledgeItemRepository itemRepository;
    private final KnowledgeBaseRepository kbRepository;

    public TagUseCase(KbTagRepository tagRepository,
                      KnowledgeItemRepository itemRepository,
                      KnowledgeBaseRepository kbRepository) {
        this.tagRepository = tagRepository;
        this.itemRepository = itemRepository;
        this.kbRepository = kbRepository;
    }

    /** 列出标签（含 ID/颜色/描述/排序 + 文档数），按 sortOrder 再 docCount 降序。 */
    public List<Map<String, Object>> list(Long kbId, String keyword) {
        List<KbTagEntity> registry = tagRepository.listByKb(kbId);
        Map<String, Integer> docCount = countByTagName(kbId);

        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (KbTagEntity t : registry) {
            if (!kw.isEmpty() && !t.getName().toLowerCase().contains(kw)) {
                continue;
            }
            result.add(toMap(t, docCount.getOrDefault(t.getName(), 0)));
            seen.add(t.getName());
        }
        // 历史自由录入但未注册的标签，补一条仅含名称+文档数的记录（无 ID）
        for (Map.Entry<String, Integer> e : docCount.entrySet()) {
            if (seen.contains(e.getKey())) {
                continue;
            }
            if (!kw.isEmpty() && !e.getKey().toLowerCase().contains(kw)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", null);
            row.put("name", e.getKey());
            row.put("docCount", e.getValue());
            row.put("registered", false);
            result.add(row);
        }
        return result;
    }

    public Map<String, Object> create(Long kbId, String name, String color, String description, Integer sortOrder) {
        requireKb(kbId);
        String normalized = normalizeName(name);
        if (tagRepository.findByName(kbId, normalized) != null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "标签已存在: " + normalized);
        }
        KbTagEntity entity = new KbTagEntity();
        entity.setKbId(kbId);
        entity.setName(normalized);
        entity.setColor(color);
        entity.setDescription(description);
        entity.setSortOrder(sortOrder == null ? 0 : sortOrder);
        tagRepository.save(entity);
        LOGGER.info("【标签】创建 | kbId={} | tagId={} | name={}", kbId, entity.getId(), normalized);
        return toMap(entity, 0);
    }

    public Map<String, Object> update(Long kbId, Long tagId, String name, String color,
                                      String description, Integer sortOrder) {
        KbTagEntity entity = tagRepository.findById(tagId);
        if (entity == null || !kbId.equals(entity.getKbId())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "标签不存在或不属于该知识库");
        }
        if (name != null && !name.isBlank()) {
            String normalized = normalizeName(name);
            KbTagEntity dup = tagRepository.findByName(kbId, normalized);
            if (dup != null && !dup.getId().equals(tagId)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "标签名已存在: " + normalized);
            }
            entity.setName(normalized);
        }
        if (color != null) entity.setColor(color);
        if (description != null) entity.setDescription(description);
        if (sortOrder != null) entity.setSortOrder(sortOrder);
        tagRepository.update(entity);
        return toMap(entity, countByName(kbId, entity.getName()));
    }

    public void delete(Long kbId, Long tagId) {
        if (!tagRepository.delete(tagId, kbId)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "标签不存在或不属于该知识库");
        }
        LOGGER.info("【标签】删除 | kbId={} | tagId={}（历史文档 ext_attrs.tags 保留，不影响检索）", kbId, tagId);
    }

    /** 供自动打标/批量打标使用：确保名称在字典中存在（幂等 find-or-create）。 */
    public KbTagEntity findOrCreate(Long kbId, String name) {
        String normalized = normalizeName(name);
        KbTagEntity existing = tagRepository.findByName(kbId, normalized);
        if (existing != null) {
            return existing;
        }
        return createEntityOnly(kbId, normalized);
    }

    private KbTagEntity createEntityOnly(Long kbId, String name) {
        KbTagEntity entity = new KbTagEntity();
        entity.setKbId(kbId);
        entity.setName(name);
        entity.setSortOrder(0);
        tagRepository.save(entity);
        return entity;
    }

    private Map<String, Integer> countByTagName(Long kbId) {
        List<KnowledgeItemEntity> items = itemRepository.findItemsByKbId(kbId);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (KnowledgeItemEntity item : items) {
            for (String tag : itemRepository.extractTagNamesFromExtAttrs(item.getExtAttrs())) {
                counts.merge(tag, 1, Integer::sum);
            }
        }
        return counts;
    }

    private int countByName(Long kbId, String name) {
        return countByTagName(kbId).getOrDefault(name, 0);
    }

    private Map<String, Object> toMap(KbTagEntity t, int docCount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", t.getId());
        row.put("name", t.getName());
        row.put("color", t.getColor());
        row.put("description", t.getDescription());
        row.put("sortOrder", t.getSortOrder());
        row.put("docCount", docCount);
        row.put("registered", true);
        return row;
    }

    private String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "标签名不能为空");
        }
        String n = name.trim();
        if (n.length() > 64) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "标签名最长 64 字符");
        }
        return n;
    }

    private void requireKb(Long kbId) {
        if (kbRepository.findById(kbId) == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识库不存在");
        }
    }
}
