package com.airag.application.structuredsource.builtin.pointsprd;

import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.application.structuredsource.model.StructuredSourceEntityProjection;
import com.airag.application.structuredsource.model.StructuredSourceIngestionProfile;
import com.airag.application.structuredsource.model.StructuredSourceProjection;
import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.application.structuredsource.model.StructuredSourceRelationProjection;
import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import com.airag.application.structuredsource.spi.StructuredSourceTemplate;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * ``points-prd-json/v1`` 的确定性投影模板。
 *
 * <p>此模板只消费明确的 JSON 字段并生成固定的六种实体和受限关系；不执行任何动态代码、
 * 查询或模型调用。上游负责业务内容正确性，模板负责数据结构与引用完整性。</p>
 */
@Component
public class PointsPrdJsonTemplate implements StructuredSourceTemplate {

    public static final String TEMPLATE_ID = "points-prd-json";
    public static final String TEMPLATE_VERSION = "1";
    public static final String INPUT_FORMAT = "application/json";
    private static final String NAMESPACE = "points-prd";
    private static final int MAX_ENTITIES = 1000;
    private static final int MAX_RELATIONS = 5000;
    private static final Set<String> ENTITY_TYPES = Set.of(
            "story", "feature", "page", "field", "acceptance", "stateMachine", "prdDoc");
    // 六类结构化字段之外的顶层字段统一收集为「PRD 补充说明」正文实体（可检索、不参与关系推导），
    // 使上游可直接按完整 PRD JSON（含 businessFlow/nonFunctional 等）发布，且后续新增补充字段无需改模板。
    private static final String SUPPLEMENTARY_ENTITY_ID = "prd-overview";
    private static final String SUPPLEMENTARY_ENTITY_TYPE = "prdDoc";
    // relation 语义 → 影响传播方向（相对 from→to）。PRD 需求间均为双向影响（both），
    // 与系统图谱 CALLS/DEPENDS_ON 的 reverse 单向影响区分开。
    private static final Map<String, String> RELATION_IMPACT_DIRECTIONS = Map.of(
            "dependsOn", "both",
            "requiredBy", "both",
            "mappedTo", "both",
            "constrainedBy", "both",
            "owns", "both",
            "ownedBy", "both");

    private final ObjectMapper objectMapper = JsonMapper.builder()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    @Override
    public StructuredSourceTemplateKey key() {
        return new StructuredSourceTemplateKey(TEMPLATE_ID, TEMPLATE_VERSION, INPUT_FORMAT);
    }

    @Override
    public String sourceNamespace() {
        return NAMESPACE;
    }

    /**
     * 校验受限 PRD JSON 并确定性投影为正文实体及声明关系。
     *
     * <p>所有未知字段、别名歧义、重复身份和无效关系端点均在此阶段拒绝，确保发布核心获得所有权前
     * 不会产生任务或图谱副作用。生成的字段、验收和状态机 ID 也参与跨类型全局唯一性校验。</p>
     *
     * @param context 服务端创建的来源上下文；模板不修改其中的范围信息
     * @param root 已反序列化的 PRD 业务内容
     * @return 可由通用发布核心处理的确定性投影
     */
    @Override
    public StructuredSourceProjection project(StructuredSourcePublishContext context, Map<String, Object> root) {
        allowOnly(root, "content", Set.of("userStories", "features", "systemPages", "pages", "fields",
                "acceptanceCriteria", "stateMachine", "businessFlow", "dependencySummary", "nonFunctional",
                "riskNotes", "publishedDocument"));
        // publishedDocument 是上游根据同一结构化字段生成的成品 Markdown；当前模板已按结构化字段
        // 拆成可追溯实体正文，故只兼容接收、不额外入库，避免整篇 PRD 与实体正文重复索引。
        if (root.containsKey("publishedDocument") && !(root.get("publishedDocument") instanceof Map<?, ?>)) {
            throw badRequest("publishedDocument must be an object");
        }
        List<Map<String, Object>> stories = objects(root.get("userStories"), "userStories", Set.of(
                "storyId", "role", "action", "benefit", "description", "prerequisiteIds", "prerequisiteNotes",
                "pageIds", "systemPageIds"));
        List<Map<String, Object>> features = objects(root.get("features"), "features", Set.of(
                "featureId", "name", "priority", "description", "prerequisiteIds", "prerequisiteNotes",
                "pageIds", "systemPageIds"));
        List<Map<String, Object>> pages = mergeSystemPagesAndPages(root);
        List<Map<String, Object>> fields = objects(root.get("fields"), "fields", Set.of(
                "name", "displayName", "type", "dataType", "required", "validation", "maxLength"));
        List<Object> acceptanceCriteria = values(root.get("acceptanceCriteria"), "acceptanceCriteria");
        validateAcceptanceCriteria(acceptanceCriteria);
        Map<String, Object> stateMachine = object(root.get("stateMachine"), "stateMachine", false);
        allowOnly(stateMachine, "stateMachine", Set.of("stateMachineId", "name", "mermaidCode", "transitions",
                "relatedFeatureIds", "featureIds", "relatedPageIds", "pageIds"));
        rejectAmbiguousAlias(stateMachine, "stateMachine", "relatedFeatureIds", "featureIds");
        rejectAmbiguousAlias(stateMachine, "stateMachine", "relatedPageIds", "pageIds");
        validateStateMachineTransitions(values(stateMachine.get("transitions"), "stateMachine.transitions"));

        EntityDraft supplementary = supplementaryDraft(root);
        ensureLimit(stories.size() + features.size() + pages.size() + fields.size() + acceptanceCriteria.size()
                + (stateMachine.isEmpty() ? 0 : 1) + (supplementary == null ? 0 : 1));
        Map<String, Map<String, Object>> storyById = index(stories, "storyId", "userStories");
        Map<String, Map<String, Object>> featureById = index(features, "featureId", "features");
        Map<String, Map<String, Object>> pageById = index(pages, "pageId", "systemPages/pages");
        Map<String, Map<String, Object>> fieldByName = index(fields, "name", "fields");

        validateStoryReferences(storyById, pageById);
        validateFeatureReferences(featureById, pageById, featureById);
        validatePageReferences(pageById, storyById, featureById);

        List<Acceptance> acceptances = acceptances(acceptanceCriteria, featureById.keySet(), storyById.keySet());
        Map<String, List<Relation>> outgoing = new LinkedHashMap<>();
        List<EntityDraft> drafts = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : storyById.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> item = entry.getValue();
            String action = required(item, "action", "story " + id);
            List<String> pageIds = sourcePageIds(item, "story " + id);
            Map<String, Object> content = mapOf(
                    "role", required(item, "role", "story " + id),
                    "action", action,
                    "benefit", required(item, "benefit", "story " + id),
                    "description", required(item, "description", "story " + id),
                    "prerequisites", strings(item.get("prerequisiteIds"), "story " + id + ".prerequisiteIds"),
                    "pageIds", pageIds);
            for (String prerequisite : strings(item.get("prerequisiteIds"), "story " + id + ".prerequisiteIds")) {
                link(outgoing, id, "story", prerequisite, "story", "dependsOn", "requiredBy", "前置故事");
            }
            for (String pageId : pageIds) {
                link(outgoing, id, "story", pageId, "page", "mappedTo", "mappedTo", "故事承载页面");
            }
            for (Acceptance acceptance : acceptances) {
                if (acceptance.storyIds.contains(id)) {
                    link(outgoing, id, "story", acceptance.id, "acceptance", "constrainedBy", "constrainedBy", "验收标准约束");
                }
            }
            drafts.add(new EntityDraft(id, "story", action, content, "用户故事"));
        }

        for (Map.Entry<String, Map<String, Object>> entry : featureById.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> item = entry.getValue();
            String name = required(item, "name", "feature " + id);
            List<String> pageIds = sourcePageIds(item, "feature " + id);
            Map<String, Object> content = mapOf(
                    "name", name,
                    "priority", required(item, "priority", "feature " + id),
                    "description", required(item, "description", "feature " + id),
                    "prerequisites", strings(item.get("prerequisiteIds"), "feature " + id + ".prerequisiteIds"),
                    "pageIds", pageIds);
            for (String prerequisite : strings(item.get("prerequisiteIds"), "feature " + id + ".prerequisiteIds")) {
                link(outgoing, id, "feature", prerequisite, "feature", "dependsOn", "requiredBy", "前置功能");
            }
            for (String pageId : pageIds) {
                link(outgoing, id, "feature", pageId, "page", "mappedTo", "mappedTo", "功能承载页面");
            }
            for (Acceptance acceptance : acceptances) {
                if (acceptance.featureIds.contains(id)) {
                    link(outgoing, id, "feature", acceptance.id, "acceptance", "constrainedBy", "constrainedBy", "验收标准");
                }
            }
            drafts.add(new EntityDraft(id, "feature", name, content, "功能"));
        }

        for (Map.Entry<String, Map<String, Object>> entry : pageById.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> item = entry.getValue();
            String name = requiredAny(item, List.of("pageName", "name"), "page " + id);
            Map<String, Object> content = mapOf(
                    "name", name,
                    "function", requiredAny(item, List.of("pageFunction", "function"), "page " + id),
                    "remarks", string(item.get("remarks")),
                    "featureIds", strings(item.get("featureIds"), "page " + id + ".featureIds"),
                    "storyIds", strings(item.get("storyIds"), "page " + id + ".storyIds"));
            for (String featureId : strings(item.get("featureIds"), "page " + id + ".featureIds")) {
                link(outgoing, id, "page", featureId, "feature", "mappedTo", "mappedTo", "页面承载功能");
            }
            for (String storyId : strings(item.get("storyIds"), "page " + id + ".storyIds")) {
                link(outgoing, id, "page", storyId, "story", "mappedTo", "mappedTo", "页面承载故事");
            }
            drafts.add(new EntityDraft(id, "page", name, content, "页面"));
        }

        int fieldNo = 1;
        for (Map.Entry<String, Map<String, Object>> entry : fieldByName.entrySet()) {
            String fieldName = entry.getKey();
            Map<String, Object> item = entry.getValue();
            String id = String.format(Locale.ROOT, "field-%02d", fieldNo++);
            String name = required(item, "displayName", "field " + fieldName);
            Map<String, Object> content = mapOf(
                    "name", fieldName, "displayName", name,
                    "dataType", requiredAny(item, List.of("type", "dataType"), "field " + fieldName),
                    "required", Boolean.TRUE.equals(item.get("required")),
                    "validation", string(item.get("validation")), "maxLength", item.getOrDefault("maxLength", 0));
            drafts.add(new EntityDraft(id, "field", name, content, "数据字段"));
        }

        for (Acceptance acceptance : acceptances) {
            Map<String, Object> content = mapOf("text", acceptance.text,
                    "relatedFeatureIds", acceptance.featureIds, "relatedStoryIds", acceptance.storyIds);
            for (String featureId : acceptance.featureIds) {
                link(outgoing, acceptance.id, "acceptance", featureId, "feature", "constrainedBy", "constrainedBy", "约束功能");
            }
            for (String storyId : acceptance.storyIds) {
                link(outgoing, acceptance.id, "acceptance", storyId, "story", "constrainedBy", "constrainedBy", "约束故事");
            }
            drafts.add(new EntityDraft(acceptance.id, "acceptance", acceptance.name, content, "验收标准"));
        }

        if (!stateMachine.isEmpty()) {
            String id = string(stateMachine.get("stateMachineId"));
            if (id.isBlank()) {
                id = "state-machine-1";
            }
            String name = string(stateMachine.get("name"));
            if (name.isBlank()) {
                name = "状态机";
            }
            List<String> featureIds = strings(
                    stateMachine.containsKey("relatedFeatureIds")
                            ? stateMachine.get("relatedFeatureIds") : stateMachine.get("featureIds"),
                    "stateMachine.relatedFeatureIds");
            List<String> pageIds = strings(
                    stateMachine.containsKey("relatedPageIds")
                            ? stateMachine.get("relatedPageIds") : stateMachine.get("pageIds"),
                    "stateMachine.relatedPageIds");
            Map<String, Object> content = mapOf("name", name, "mermaidCode", string(stateMachine.get("mermaidCode")),
                    "transitions", values(stateMachine.get("transitions"), "stateMachine.transitions"),
                    "relatedFeatureIds", featureIds, "relatedPageIds", pageIds);
            for (String featureId : featureIds) {
                if (featureById.containsKey(featureId)) {
                    link(outgoing, id, "stateMachine", featureId, "feature", "ownedBy", "owns", "所属功能");
                }
            }
            for (String pageId : pageIds) {
                if (pageById.containsKey(pageId)) {
                    link(outgoing, id, "stateMachine", pageId, "page", "mappedTo", "mappedTo", "相关页面");
                }
            }
            drafts.add(new EntityDraft(id, "stateMachine", name, content, "状态机"));
        }

        List<StructuredSourceEntityProjection> projected = new ArrayList<>();
        List<StructuredSourceRelationProjection> projectedRelations = new ArrayList<>();
        for (EntityDraft draft : drafts) {
            List<Relation> relations = outgoing.getOrDefault(draft.id(), List.of());
            add(projected, projectedRelations, draft.id(), draft.type(), draft.name(),
                    markdown(draft.heading(), draft.id(), draft.content(), relations), draft.content(), relations);
        }
        if (supplementary != null) {
            add(projected, projectedRelations, supplementary.id(), supplementary.type(), supplementary.name(),
                    markdown(supplementary.heading(), supplementary.id(), supplementary.content(), List.of()),
                    supplementary.content(), List.of());
        }

        int relationCount = projectedRelations.size();
        // 最终校验覆盖原始和生成 ID，防止跨类型碰撞或悬空端点在正文任务创建后才暴露。
        ensureUniqueProjectedIds(projected);
        ensureProjectedRelationEndpoints(projected, projectedRelations);
        if (projected.size() > MAX_ENTITIES || relationCount > MAX_RELATIONS) {
            throw badRequest("Structured PRD exceeds entity or relation limit");
        }
        return new StructuredSourceProjection(projected, projectedRelations,
                new StructuredSourceIngestionProfile("prd", List.of("points-prd"), Map.of("templateDomain", "points-prd")));
    }

    private void add(List<StructuredSourceEntityProjection> projected,
                     List<StructuredSourceRelationProjection> relations, String id, String type, String name,
                     String markdown, Map<String, Object> content, List<Relation> declared) {
        if (!ENTITY_TYPES.contains(type)) {
            throw badRequest("Unsupported entity type: " + type);
        }
        String contentHash = "sha256:" + hash(content);
        projected.add(new StructuredSourceEntityProjection(id, type, name, markdown, contentHash,
                mapOf("entityType", type, "entityId", id, "contentHash", contentHash)));
        // 同一源实体的重复语义边只投影一次，保证 manifest 内容与版本 hash 稳定。
        Set<String> seen = new HashSet<>();
        for (Relation relation : declared) {
            String key = relation.type + "|" + relation.targetType + "|" + relation.targetId;
            if (seen.add(key)) {
                relations.add(new StructuredSourceRelationProjection(id, relation.targetId,
                        relation.type, id, relation.impactDirection));
            }
        }
    }

    private void link(Map<String, List<Relation>> outgoing, String fromId, String fromType,
                      String toId, String toType, String forwardType, String reverseType, String note) {
        outgoing.computeIfAbsent(fromId, ignored -> new ArrayList<>())
                .add(relation(forwardType, toType, toId, note));
        outgoing.computeIfAbsent(toId, ignored -> new ArrayList<>())
                .add(relation(reverseType, fromType, fromId, note));
    }

    private List<Acceptance> acceptances(List<Object> raw, Set<String> featureIds, Set<String> storyIds) {
        List<Acceptance> result = new ArrayList<>();
        int number = 1;
        for (Object candidate : raw) {
            String text;
            List<String> linkedFeatures = new ArrayList<>();
            List<String> linkedStories = new ArrayList<>();
            if (candidate instanceof String) {
                text = nonBlank((String) candidate, "acceptanceCriteria[" + (number - 1) + "]");
            } else if (candidate instanceof Map<?, ?>) {
                Map<String, Object> item = cast((Map<?, ?>) candidate);
                text = required(item, "text", "acceptanceCriteria[" + (number - 1) + "]");
                linkedFeatures.addAll(strings(item.get("relatedFeatureIds"), "acceptance relatedFeatureIds"));
                linkedStories.addAll(strings(item.get("relatedStoryIds"), "acceptance relatedStoryIds"));
            } else {
                throw badRequest("acceptanceCriteria entries must be strings or objects");
            }
            for (String featureId : linkedFeatures) {
                if (!featureIds.contains(featureId)) throw badRequest("Unknown acceptance feature: " + featureId);
            }
            for (String storyId : linkedStories) {
                if (!storyIds.contains(storyId)) throw badRequest("Unknown acceptance story: " + storyId);
            }
            result.add(new Acceptance(String.format(Locale.ROOT, "acceptance-%02d", number),
                    "验收标准-" + String.format(Locale.ROOT, "%02d", number), text, linkedFeatures, linkedStories));
            number++;
        }
        return result;
    }

    private void validateStoryReferences(Map<String, Map<String, Object>> stories,
                                         Map<String, Map<String, Object>> pages) {
        for (Map.Entry<String, Map<String, Object>> entry : stories.entrySet()) {
            for (String pageId : sourcePageIds(entry.getValue(), "story " + entry.getKey())) {
                if (!pages.containsKey(pageId)) throw badRequest("Unknown story page: " + pageId);
            }
            for (String prerequisite : strings(entry.getValue().get("prerequisiteIds"), "story prerequisiteIds")) {
                if (!stories.containsKey(prerequisite)) throw badRequest("Unknown story prerequisite: " + prerequisite);
            }
        }
    }

    private void validateFeatureReferences(Map<String, Map<String, Object>> features,
                                           Map<String, Map<String, Object>> pages,
                                           Map<String, Map<String, Object>> allFeatures) {
        for (Map.Entry<String, Map<String, Object>> entry : features.entrySet()) {
            for (String pageId : sourcePageIds(entry.getValue(), "feature " + entry.getKey())) {
                if (!pages.containsKey(pageId)) throw badRequest("Unknown feature page: " + pageId);
            }
            for (String prerequisite : strings(entry.getValue().get("prerequisiteIds"), "feature prerequisiteIds")) {
                if (!allFeatures.containsKey(prerequisite)) throw badRequest("Unknown feature prerequisite: " + prerequisite);
            }
        }
    }

    private void validatePageReferences(Map<String, Map<String, Object>> pages,
                                        Map<String, Map<String, Object>> stories,
                                        Map<String, Map<String, Object>> features) {
        for (Map.Entry<String, Map<String, Object>> entry : pages.entrySet()) {
            for (String storyId : strings(entry.getValue().get("storyIds"), "page storyIds")) {
                if (!stories.containsKey(storyId)) throw badRequest("Unknown page story: " + storyId);
            }
            for (String featureId : strings(entry.getValue().get("featureIds"), "page featureIds")) {
                if (!features.containsKey(featureId)) throw badRequest("Unknown page feature: " + featureId);
            }
        }
    }

    private EntityDraft supplementaryDraft(Map<String, Object> root) {
        ensureSupplementaryNotDuplicate(root);
        StringBuilder body = new StringBuilder();
        appendSupplementary(body, root.get("businessFlow"), "业务流程说明", "mainFlow", "altFlows", "exceptionFlows");
        appendSupplementary(body, root.get("dependencySummary"), "依赖系统摘要", "items");
        appendSupplementary(body, root.get("nonFunctional"), "非功能需求", "concurrency", "performance", "retention", "security");
        appendSupplementary(body, root.get("riskNotes"), "风险说明", "items");
        if (body.length() == 0) {
            return null;
        }
        return new EntityDraft(SUPPLEMENTARY_ENTITY_ID, SUPPLEMENTARY_ENTITY_TYPE,
                "PRD 补充说明", Map.of("name", "PRD 补充说明", "sections", body.toString()), "PRD 补充说明");
    }

    private void ensureSupplementaryNotDuplicate(Map<String, Object> root) {
        List<Object> raw = values(root.get("userStories"), "userStories");
        for (Object item : raw) {
            Map<String, Object> object = cast((Map<?, ?>) item);
            if (SUPPLEMENTARY_ENTITY_ID.equals(string(object.get("storyId")))) {
                throw badRequest("storyId conflicts with supplementary entity id: " + SUPPLEMENTARY_ENTITY_ID);
            }
        }
        if (SUPPLEMENTARY_ENTITY_ID.equals(string(root.get("stateMachine") instanceof Map<?, ?>
                ? cast((Map<?, ?>) root.get("stateMachine")).get("stateMachineId") : null))) {
            throw badRequest("stateMachineId conflicts with supplementary entity id: " + SUPPLEMENTARY_ENTITY_ID);
        }
    }

    private void appendSupplementary(StringBuilder body, Object value, String title, String... keys) {
        if (value == null) {
            return;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> object = cast(map);
            StringBuilder section = new StringBuilder();
            for (String key : keys) {
                Object part = object.get(key);
                if (part == null) {
                    continue;
                }
                if (part instanceof Collection<?> && ((Collection<?>) part).isEmpty()) {
                    continue;
                }
                if (part instanceof Map<?, ?> && ((Map<?, ?>) part).isEmpty()) {
                    continue;
                }
                String text = (part instanceof Collection<?> || part instanceof Map<?, ?>)
                        ? valueText(part) : String.valueOf(part);
                section.append("- ").append(key).append("：").append(text).append("\n");
            }
            if (section.length() == 0) {
                return;
            }
            body.append("## ").append(title).append("\n").append(section).append("\n");
        } else if (value instanceof Collection<?> && !((Collection<?>) value).isEmpty()) {
            body.append("## ").append(title).append("\n")
                    .append("- ").append(valueText(value)).append("\n\n");
        }
    }

    private List<String> sourcePageIds(Map<String, Object> item, String field) {
        Object value = item.containsKey("systemPageIds") ? item.get("systemPageIds") : item.get("pageIds");
        return strings(value, field + ".pageIds");
    }

    private void validateAcceptanceCriteria(List<Object> raw) {
        for (int index = 0; index < raw.size(); index++) {
            Object candidate = raw.get(index);
            if (candidate instanceof Map<?, ?>) {
                allowOnly(cast((Map<?, ?>) candidate), "acceptanceCriteria[" + index + "]",
                        Set.of("text", "relatedFeatureIds", "relatedStoryIds"));
            } else if (!(candidate instanceof String)) {
                throw badRequest("acceptanceCriteria entries must be strings or objects");
            }
        }
    }

    private void validateStateMachineTransitions(List<Object> transitions) {
        for (int index = 0; index < transitions.size(); index++) {
            Object candidate = transitions.get(index);
            if (!(candidate instanceof Map<?, ?>)) {
                throw badRequest("stateMachine.transitions entries must be objects");
            }
            Map<String, Object> transition = cast((Map<?, ?>) candidate);
            String path = "stateMachine.transitions[" + index + "]";
            allowOnly(transition, path, Set.of("from", "to", "event", "pointsRefund"));
            required(transition, "from", path);
            required(transition, "to", path);
            required(transition, "event", path);
            Object pointsRefund = transition.get("pointsRefund");
            if (pointsRefund != null && !(pointsRefund instanceof Boolean)) {
                throw badRequest(path + ".pointsRefund must be a boolean");
            }
        }
    }

    private void allowOnly(Map<String, Object> value, String path, Set<String> allowed) {
        for (String field : value.keySet()) {
            if (!allowed.contains(field)) {
                throw badRequest(path + " contains unsupported field: " + field);
            }
        }
    }

    private void rejectAmbiguousAlias(Map<String, Object> value, String path, String first, String second) {
        if (value.containsKey(first) && value.containsKey(second)) {
            throw badRequest(path + " must not provide both " + first + " and " + second);
        }
    }

    /**
     * 合并 {@code systemPages} 与 {@code pages} 两个顶层别名。
     *
     * <p>两种名字经常同时出现且内容一致（上游按需同时导出）。这里按 {@code pageId} 去重后合并，
     * 而不是直接拒绝，避免对上游「重复但一致」的载荷误报错。单页内 {@code pageName}/{@code name}、
     * {@code pageFunction}/{@code function} 仍禁止并存。</p>
     */
    private List<Map<String, Object>> mergeSystemPagesAndPages(Map<String, Object> root) {
        List<Map<String, Object>> systemPages = objects(root.get("systemPages"), "systemPages",
                Set.of("pageId", "pageName", "name", "pageFunction", "function", "remarks", "featureIds", "storyIds"));
        List<Map<String, Object>> pages = objects(root.get("pages"), "pages",
                Set.of("pageId", "pageName", "name", "pageFunction", "function", "remarks", "featureIds", "storyIds"));
        if (systemPages.isEmpty() && pages.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        for (Map<String, Object> page : systemPages) {
            merged.put(required(page, "pageId", "systemPages"), page);
        }
        for (Map<String, Object> page : pages) {
            String pageId = required(page, "pageId", "pages");
            if (merged.containsKey(pageId)) {
                continue;
            }
            merged.put(pageId, page);
        }
        return new ArrayList<>(merged.values());
    }

    private void ensureUniqueProjectedIds(List<StructuredSourceEntityProjection> projected) {
        Set<String> ids = new HashSet<>();
        for (StructuredSourceEntityProjection entity : projected) {
            if (!ids.add(entity.externalId())) {
                throw badRequest("Duplicate projected externalId: " + entity.externalId());
            }
        }
    }

    private void ensureProjectedRelationEndpoints(List<StructuredSourceEntityProjection> projected,
                                                  List<StructuredSourceRelationProjection> relations) {
        Set<String> ids = new HashSet<>();
        for (StructuredSourceEntityProjection entity : projected) {
            ids.add(entity.externalId());
        }
        for (StructuredSourceRelationProjection relation : relations) {
            if (!ids.contains(relation.fromExternalId()) || !ids.contains(relation.toExternalId())) {
                throw badRequest("Projected relation endpoint is unknown: " + relation.fromExternalId()
                        + " -> " + relation.toExternalId());
            }
        }
    }

    private Relation relation(String type, String targetType, String targetId, String note) {
        if (!RELATION_IMPACT_DIRECTIONS.containsKey(type)) throw badRequest("Unsupported relation: " + type);
        return new Relation(type, targetType, targetId, note, RELATION_IMPACT_DIRECTIONS.get(type));
    }

    private String markdown(String heading, String id, Map<String, Object> content, List<Relation> relations) {
        StringBuilder result = new StringBuilder("# ").append(heading).append("：")
                .append(content.getOrDefault("name", content.getOrDefault("action", id))).append("\n\n")
                .append("- 实体 ID：").append(id).append("\n");
        for (Map.Entry<String, Object> entry : content.entrySet()) {
            if (entry.getValue() != null && !String.valueOf(entry.getValue()).isBlank()) {
                result.append("- ").append(entry.getKey()).append("：").append(valueText(entry.getValue())).append("\n");
            }
        }
        if (!relations.isEmpty()) {
            result.append("\n## 关系图谱\n");
            for (Relation relation : relations) {
                result.append("- ").append(relation.type).append(" → ").append(relation.targetId)
                        .append("（").append(relation.note).append("）\n");
            }
        }
        return result.toString();
    }

    private String valueText(Object value) {
        if (value instanceof Collection<?>) return String.join("、", ((Collection<?>) value).stream().map(String::valueOf).toList());
        return String.valueOf(value);
    }

    private Map<String, Map<String, Object>> index(List<Map<String, Object>> items, String idField, String label) {
        Map<String, Map<String, Object>> indexed = new LinkedHashMap<>();
        for (Map<String, Object> item : items) {
            String id = required(item, idField, label);
            if (indexed.putIfAbsent(id, item) != null) throw badRequest("Duplicate " + idField + ": " + id);
        }
        return indexed;
    }

    private List<Map<String, Object>> objects(Object value, String field) {
        return objects(value, field, null);
    }

    private List<Map<String, Object>> objects(Object value, String field, Set<String> allowedFields) {
        List<Object> raw = values(value, field);
        List<Map<String, Object>> result = new ArrayList<>();
        int index = 0;
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?>)) throw badRequest(field + " entries must be objects");
            Map<String, Object> object = cast((Map<?, ?>) item);
            if (allowedFields != null) {
                allowOnly(object, field + "[" + index + "]", allowedFields);
                if ("systemPages/pages".equals(field)) {
                    rejectAmbiguousAlias(object, field + "[" + index + "]", "pageName", "name");
                    rejectAmbiguousAlias(object, field + "[" + index + "]", "pageFunction", "function");
                }
                if ("fields".equals(field)) {
                    rejectAmbiguousAlias(object, field + "[" + index + "]", "type", "dataType");
                }
            }
            result.add(object);
            index++;
        }
        return result;
    }

    private List<Object> values(Object value, String field) {
        if (value == null) return List.of();
        if (!(value instanceof Collection<?>)) throw badRequest(field + " must be an array");
        return new ArrayList<>((Collection<?>) value);
    }

    private List<String> strings(Object value, String field) {
        List<String> result = new ArrayList<>();
        for (Object item : values(value, field)) {
            if (!(item instanceof String)) throw badRequest(field + " entries must be strings");
            result.add(nonBlank((String) item, field));
        }
        return result;
    }

    private Map<String, Object> object(Object value, String field, boolean required) {
        if (value == null) {
            if (required) throw badRequest(field + " must be an object");
            return Map.of();
        }
        if (!(value instanceof Map<?, ?>)) throw badRequest(field + " must be an object");
        return cast((Map<?, ?>) value);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Map<?, ?> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private Map<String, Object> mapOf(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) result.put(String.valueOf(values[index]), values[index + 1]);
        return result;
    }

    private void ensureLimit(int count) {
        if (count == 0 || count > MAX_ENTITIES) throw badRequest("Structured PRD must contain 1 to " + MAX_ENTITIES + " entities");
    }

    private String required(Map<String, Object> value, String field, String context) {
        return nonBlank(stringValue(value.get(field), context + "." + field), context + "." + field);
    }

    private String requiredAny(Map<String, Object> value, List<String> fields, String context) {
        for (String field : fields) {
            String candidate = stringValue(value.get(field), context + "." + field);
            if (!candidate.isBlank()) return candidate.trim();
        }
        throw badRequest(context + " is missing " + String.join(" or ", fields));
    }

    private String nonBlank(String value, String field) {
        if (value == null || value.isBlank()) throw badRequest(field + " must be non-empty");
        return value.trim();
    }

    private String string(Object value) { return stringValue(value, "value"); }

    private String stringValue(Object value, String field) {
        if (value == null) return "";
        if (!(value instanceof String)) throw badRequest(field + " must be a string");
        return (String) value;
    }

    private String hash(Object value) {
        try {
            byte[] bytes = objectMapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder();
            for (byte item : digest) result.append(String.format("%02x", item));
            return result.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to hash structured source", exception);
        }
    }

    private BizException badRequest(String message) { return new BizException(ErrorCodes.BAD_REQUEST, message); }

    private record Relation(String type, String targetType, String targetId, String note, String impactDirection) { }
    private record Acceptance(String id, String name, String text, List<String> featureIds, List<String> storyIds) { }
    private record EntityDraft(String id, String type, String name,
                               Map<String, Object> content, String heading) { }
}
