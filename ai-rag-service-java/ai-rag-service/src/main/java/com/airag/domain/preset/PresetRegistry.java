package com.airag.domain.preset;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * RAG 参数预设模版注册中心。
 *
 * <p>提供预设模版列表和按 key 查参数的能力，供：
 * <ul>
 *   <li>SystemController.getPresets() — 前端下拉框数据源</li>
 *   <li>KnowledgeItemDomainService.mergeRuntimeConfig() — 任务创建时合并文档级模版参数</li>
 * </ul>
 *
 * <p>设计依据：{@code RAG参数架构重构设计方案.md}</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Component
public class PresetRegistry {

    /**
     * 根据预设 key 返回参数 Map。
     *
     * @param presetKey 预设标识，如 "technical_design"
     * @return 参数 Map，key 不存在时返回 null
     */
    public Map<String, Object> getPresetParams(String presetKey) {
        if (presetKey == null || presetKey.isBlank()) {
            return null;
        }
        for (Map<String, Object> preset : buildPresets()) {
            if (presetKey.equals(preset.get("key"))) {
                @SuppressWarnings("unchecked")
                Map<String, Object> params = (Map<String, Object>) preset.get("params");
                return params;
            }
        }
        return null;
    }

    /**
     * 检查预设 key 是否存在。
     */
    public boolean exists(String presetKey) {
        return getPresetParams(presetKey) != null;
    }

    /**
     * 构建全部预设模版列表，供前端下拉框渲染。
     */
    public List<Map<String, Object>> buildPresets() {
        return List.of(
            preset("technical_design", "技术设计文档", "📄",
                "适用于技术方案、设计文档、架构说明，侧重结构化标题检索",
                new String[]{"md", "markdown", "docx", "pdf"},
                params(800, 150, "title", "standard", true, true, true, true, false, true, false, true,
                    "hybrid", 30, 30, 10, 0.45, 0.40, 0.15, 0.10, 0.05, 10, 15, 0.30, 6, 4096, 0.1, 0.35)),
            preset("prd", "PRD/需求文档", "📋",
                "适用于产品需求文档，侧重语义理解和标题导航",
                new String[]{"md", "docx", "doc"},
                params(600, 100, "title", "standard", true, true, true, true, false, true, false, true,
                    "hybrid", 25, 20, 15, 0.55, 0.25, 0.20, 0.10, 0.05, 10, 12, 0.25, 5, 4096, 0.2, 0.35)),
            preset("faq", "FAQ/问答对", "❓",
                "适用于 FAQ 文档，QA 对精准分割，关键词精准匹配",
                new String[]{"md", "txt", "csv", "xlsx"},
                params(500, 0, "faq", "light", false, false, false, false, false, true, false, false,
                    "hybrid", 15, 15, 10, 0.60, 0.25, 0.15, 0.10, 0.05, 10, 8, 0.40, 3, 4096, 0.1, 0.35)),
            preset("table", "表格/数据密集文档", "📊",
                "适用于数据表格、统计报表，BM25 权重优先、表格优先分块",
                new String[]{"xlsx", "csv", "md"},
                params(600, 0, "table_first", "light", false, false, false, false, false, false, false, false,
                    "hybrid", 30, 40, 5, 0.30, 0.60, 0.10, 0.05, 0.05, 5, 20, 0.20, 8, 4096, 0.1, 0.35)),
            preset("long_text", "长文本/规范制度", "📖",
                "适用于手册、规范、制度等长文档，大分片 + 大候选集",
                new String[]{"pdf", "docx", "md"},
                params(1200, 200, "title", "strict", true, true, true, true, true, true, true, true,
                    "hybrid", 40, 40, 15, 0.45, 0.35, 0.20, 0.10, 0.05, 10, 20, 0.25, 8, 4096, 0.1, 0.35)),
            preset("code", "代码文档", "💻",
                "适用于源代码文件，BM25 优先，宽松清洗避免破坏语法",
                new String[]{"java", "py", "js", "ts", "go", "cpp", "sh", "rb", "rs"},
                params(1000, 0, "general", "light", false, false, false, false, false, false, false, false,
                    "hybrid", 30, 40, 5, 0.35, 0.55, 0.10, 0.05, 0.05, 5, 15, 0.20, 5, 4096, 0.1, 0.25)),
            preset("customer_requirement", "客户需求文档", "📝",
                "适用于客户访谈、需求收集表，AI 生成 PRD 的原料，语义保真优先",
                new String[]{"docx", "xlsx", "txt"},
                params(500, 100, "paragraph", "standard", true, false, true, false, false, true, false, false,
                    "hybrid", 35, 20, 5, 0.65, 0.25, 0.10, 0.10, 0.05, 10, 15, 0.20, 8, 6144, 0.3, 0.15)),
            preset("error_code", "错误码/故障手册", "🔧",
                "适用于错误码、故障排查文档，关键词精准匹配、标题权重最高",
                new String[]{"md", "txt", "docx", "csv"},
                params(400, 50, "title", "standard", true, true, true, false, false, true, false, true,
                    "keyword", 15, 40, 20, 0.20, 0.50, 0.30, 0.05, 0.05, 5, 10, 0.35, 3, 4096, 0.1, 0.35)),
            preset("meeting", "会议纪要", "💬",
                "适用于会议记录、讨论纪要，向量语义理解为主",
                new String[]{"md", "txt", "docx"},
                params(500, 100, "paragraph", "standard", true, false, true, false, false, true, false, false,
                    "hybrid", 30, 15, 5, 0.65, 0.25, 0.10, 0.10, 0.05, 10, 15, 0.20, 5, 4096, 0.2, 0.25))
        );
    }

    @SuppressWarnings("java:S107")
    private Map<String, Object> params(
        int chunkSize, int overlapSize, String chunkStrategy, String cleanLevel,
        boolean removeHeadersFooters, boolean removeTocNoise, boolean fixBrokenLines,
        boolean unifyFullwidthChars, boolean removeDuplicateParagraphs,
        boolean normalizeListMarkers, boolean removeSpecialSymbols, boolean titlePriorityEnabled,
        String searchMode, int vectorTopK, int bm25TopK, int titleTopK,
        double vectorWeight, double bm25Weight, double titleWeight, double entityWeight, double multiHitBonus,
        int entityTopK,
        int rerankTopN, double scoreThreshold,
        int contextLimit, int contextMaxTokens, double temperature, double refuseThreshold
    ) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("chunkStrategy", chunkStrategy);
        p.put("chunkSize", chunkSize);
        p.put("chunkOverlap", overlapSize);
        p.put("cleanLevel", cleanLevel);
        p.put("removeHeadersFooters", removeHeadersFooters);
        p.put("removeTocNoise", removeTocNoise);
        p.put("fixBrokenLines", fixBrokenLines);
        p.put("unifyFullwidthChars", unifyFullwidthChars);
        p.put("removeDuplicateParagraphs", removeDuplicateParagraphs);
        p.put("normalizeListMarkers", normalizeListMarkers);
        p.put("removeSpecialSymbols", removeSpecialSymbols);
        p.put("titlePriorityEnabled", titlePriorityEnabled);
        p.put("searchMode", searchMode);
        p.put("vectorTopK", vectorTopK);
        p.put("bm25TopK", bm25TopK);
        p.put("titleTopK", titleTopK);
        p.put("vectorWeight", vectorWeight);
        p.put("bm25Weight", bm25Weight);
        p.put("titleWeight", titleWeight);
        p.put("entityWeight", entityWeight);
        p.put("entityTopK", entityTopK);
        p.put("multiHitBonus", multiHitBonus);
        p.put("rerankTopN", rerankTopN);
        p.put("scoreThreshold", scoreThreshold);
        p.put("contextLimit", contextLimit);
        p.put("contextMaxTokens", contextMaxTokens);
        p.put("temperature", temperature);
        p.put("refuseThreshold", refuseThreshold);
        return p;
    }

    private Map<String, Object> preset(String key, String name, String icon, String description, String[] fileTypes, Map<String, Object> params) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("key", key);
        p.put("name", name);
        p.put("icon", icon);
        p.put("description", description);
        p.put("fileTypes", fileTypes);
        p.put("params", params);
        return p;
    }

    // ================================================================
    //  图谱配置预设模板（GraphRAG）
    // ================================================================

    /**
     * 构建图谱配置预设模板列表，供前端知识库配置页的图谱配置面板使用。
     *
     * <p>每个预设包含：entityTypes、relationTypes、impactRules 和 extractionPromptExtra，
     * 前端可直接填充到 graphConfig 表单中。</p>
     */
    public List<Map<String, Object>> buildGraphConfigPresets() {
        return List.of(
            graphPreset("code_infra", "代码基础设施", "🏗️",
                "Service/API/Database/Middleware 等微服务架构实体，适用于技术文档知识图谱",
                11, 7,
                codeInfraEntityTypes(), codeInfraRelationTypes(), List.of(), ""),
            graphPreset("prd", "PRD产品需求", "📋",
                "Story/Feature/Epic/Module/Role/Page/Field 等产品需求实体，适用于 PRD 文档知识图谱",
                6, 7,
                prdEntityTypes(), prdRelationTypes(), prdImpactRules(),
                "所有实体均来自产品需求文档（PRD），请识别需求中的业务概念而非技术概念。"),
            graphPreset("custom", "自定义", "✏️",
                "清空所有配置，从零开始手动输入实体类型、关系类型和影响分析规则",
                0, 0,
                List.of(), List.of(), List.of(), "")
        );
    }

    private Map<String, Object> graphPreset(String key, String name, String icon, String description,
                                             int entityCount, int relationCount,
                                             List<Map<String, Object>> entityTypes,
                                             List<Map<String, Object>> relationTypes,
                                             List<Map<String, Object>> impactRules,
                                             String extractionPromptExtra) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("key", key);
        p.put("name", name);
        p.put("icon", icon);
        p.put("description", description);
        p.put("entityCount", entityCount);
        p.put("relationCount", relationCount);
        Map<String, Object> gc = new LinkedHashMap<>();
        gc.put("entityTypes", entityTypes);
        gc.put("relationTypes", relationTypes);
        gc.put("impactRules", impactRules);
        gc.put("extractionPromptExtra", extractionPromptExtra);
        p.put("graphConfig", gc);
        return p;
    }

    // ---- code_infra entity types (11) ----

    private List<Map<String, Object>> codeInfraEntityTypes() {
        return List.of(
            entityType("service", "Service", "微服务应用/服务节点"),
            entityType("api", "API", "对外接口/RESTful 端点"),
            entityType("database", "Database", "数据库/数据存储"),
            entityType("middleware", "Middleware", "中间件（MQ/Cache/网关）"),
            entityType("configItem", "ConfigItem", "配置项/环境变量"),
            entityType("product", "Product", "产品线/业务产品"),
            entityType("feature", "Feature", "功能模块/特性"),
            entityType("version", "Version", "版本号/发布版本"),
            entityType("pipeline", "Pipeline", "CI/CD 流水线/构建任务"),
            entityType("upstreamSystem", "UpstreamSystem", "上游依赖系统"),
            entityType("downstreamSystem", "DownstreamSystem", "下游消费系统")
        );
    }

    // ---- code_infra relation types (7) ----

    private List<Map<String, Object>> codeInfraRelationTypes() {
        return List.of(
            relationType("calls", "调用", "服务间 RPC/HTTP 调用", entityTypes("service"), entityTypes("service")),
            relationType("dependsOn", "依赖", "编译/运行时依赖关系", entityTypes("service", "feature", "database"), entityTypes("service", "middleware", "database", "upstreamSystem")),
            relationType("contains", "包含", "模块/服务包含子组件", entityTypes("service", "feature", "product"), entityTypes("api", "configItem", "feature", "database")),
            relationType("deploysTo", "部署到", "服务部署到指定环境", entityTypes("service"), entityTypes("service", "middleware")),
            relationType("producesData", "产出数据", "服务产出数据到数据库/消息队列", entityTypes("service", "pipeline"), entityTypes("database", "middleware")),
            relationType("consumesData", "消费数据", "服务从数据库/消息队列消费数据", entityTypes("service", "feature"), entityTypes("database", "middleware")),
            relationType("upstreamOf", "上游", "版本/流水线的上下游关系", entityTypes("version", "pipeline"), entityTypes("downstreamSystem", "version"))
        );
    }

    // ---- prd entity types (6) ----

    private List<Map<String, Object>> prdEntityTypes() {
        return List.of(
            entityType("story", "Story", "用户故事/需求项"),
            entityType("feature", "Feature", "功能特性/模块"),
            entityType("epic", "Epic", "史诗级需求/大主题"),
            entityType("module", "Module", "产品模块/子系统"),
            entityType("role", "Role", "用户角色/干系人"),
            entityType("page", "Page", "产品页面/交互页面")
        );
    }

    // ---- prd relation types (7) ----

    private List<Map<String, Object>> prdRelationTypes() {
        return List.of(
            relationType("implements", "实现", "Story/Epic 由 Feature 实现", entityTypes("feature", "epic"), entityTypes("story", "feature")),
            relationType("dependsOn", "依赖", "需求间的前置依赖关系", entityTypes("story", "feature", "epic"), entityTypes("story", "feature", "epic", "module")),
            relationType("contains", "包含", "Epic 包含 Story / Module 包含 Page", entityTypes("epic", "module"), entityTypes("story", "feature", "page")),
            relationType("assignedTo", "分配给", "需求分配给角色/干系人", entityTypes("story", "feature"), entityTypes("role")),
            relationType("belongsTo", "属于", "需求归属模块/子系统", entityTypes("story", "feature", "page"), entityTypes("module", "epic")),
            relationType("linksTo", "关联", "页面与页面间的跳转/关联", entityTypes("page"), entityTypes("page", "feature")),
            relationType("verifies", "验证", "Story 验证 Feature 是否满足需求", entityTypes("story"), entityTypes("feature"))
        );
    }

    // ---- prd impact rules (9) ----

    private List<Map<String, Object>> prdImpactRules() {
        return List.of(
            impactRule("dependsOn", "*", "*", "HIGH"),
            impactRule("implements", "*", "*", "HIGH"),
            impactRule("contains", "*", "*", "MEDIUM"),
            impactRule("belongsTo", "*", "*", "MEDIUM"),
            impactRule("verifies", "*", "*", "MEDIUM"),
            impactRule("linksTo", "*", "*", "LOW"),
            impactRule("assignedTo", "*", "*", "LOW"),
            impactRule("dependsOn", "story", "feature", "DIRECT"),
            impactRule("implements", "feature", "story", "DIRECT")
        );
    }

    // ---- helpers ----

    private Map<String, Object> entityType(String type, String displayName, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("displayName", displayName);
        m.put("description", description);
        return m;
    }

    private Map<String, Object> relationType(String relation, String label, String description,
                                               List<String> sourceTypes, List<String> targetTypes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("relation", relation);
        m.put("label", label);
        m.put("description", description);
        m.put("sourceTypes", sourceTypes);
        m.put("targetTypes", targetTypes);
        return m;
    }

    @SafeVarargs
    private static List<String> entityTypes(String... types) {
        return List.of(types);
    }

    private Map<String, Object> impactRule(String relation, String sourceType, String targetType, String impactLevel) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("relation", relation);
        m.put("sourceType", sourceType);
        m.put("targetType", targetType);
        m.put("impactLevel", impactLevel);
        return m;
    }
}
