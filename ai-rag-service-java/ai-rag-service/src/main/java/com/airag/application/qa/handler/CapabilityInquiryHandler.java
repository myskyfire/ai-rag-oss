package com.airag.application.qa.handler;

import com.airag.application.qa.QuestionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 能力询问处理器 — "RAG 有没有 XXX 功能？"
 *
 * <p>通过关键词匹配 RAG 平台已知能力矩阵，判断调用方询问的功能是否已支持、
 * 部分支持、或尚未实现。支持的能力知识来源于设计文档和实现状态清单。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class CapabilityInquiryHandler implements QuestionHandler {

    private static final Logger log = LoggerFactory.getLogger(CapabilityInquiryHandler.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── 能力关键词 → 匹配结果映射 ──
    // 每个条目：{ keywords, level, featureName, detail, docRef, docSection }

    private static final CapabilityDef[] CAPABILITIES = {
        // ── 检索能力 ──
        cap("检索|搜索|search|查询", "full_match", "语义检索 / 混合检索",
            "RAG 平台已完整支持语义检索（vector）、关键词检索（BM25）、标题匹配（title_tag）和混合检索（hybrid）四种模式。"
            + "支持 ReRank 重排序、分数阈值过滤、多路召回权重自定义、排序策略、字段裁剪。"
            + "v1.7 新增 searchIntent 检索意图预设（precise/overview/troubleshoot/quick_fact/balanced）自动映射最优检索参数。",
            "RAG平台MCP接口文档（对外）.md", "§6.1 ragSearch"),
        cap("向量|vector|embedding", "full_match", "向量召回 / Embedding",
            "支持多种 Embedding 模型，通过 embedding 服务生成向量并写入 Qdrant 向量索引。支持按知识库隔离写入、批量重算 embedding、版本化管理。",
            "RAG检索与问答链路详细设计文档.md", "§3.7 Embedding 生成能力"),
        cap("BM25|关键词|keyword|全文", "full_match", "BM25 关键词召回",
            "通过 OpenSearch/ES 实现 BM25 全文检索。支持自定义权重、候选数、与向量召回的融合排序。",
            "RAG检索与问答链路详细设计文档.md", "§3.9 查询处理与检索能力"),
        cap("rerank|重排|精排", "full_match", "ReRank 重排序",
            "已接入 Reranker 服务，支持对多路召回候选集进行语义重排序。可配置 rerankTopN 裁剪、高并发降级策略。",
            "RAG检索与问答链路详细设计文档.md", "§14 Rerank 精排能力"),
        cap("标签|tag|分类.*过滤|filter.*tag", "full_match", "标签过滤检索",
            "filters.tags 支持按标签过滤检索结果。多标签为 AND 逻辑，可与其他 filter 条件（knowledgeTypes/extAttrs 等）组合。"
            + "标签体系通过 kb_tag 表管理，支持树状层级。",
            "RAG平台MCP接口文档（对外）.md", "§3 标签/KV 模式"),

        // ── 新鲜度衰减 ──
        cap("新鲜度|freshness|衰减|decay|时效|过期|过时", "full_match", "知识新鲜度衰减",
            "v1.6 已完整实现知识新鲜度衰减。支持 5 种衰减模型（EXP/GAUSS/LOGISTIC/LINEAR/NONE），"
            + "可配置半衰期、初始可信度、过时阈值。"
            + "提供 freshnessPreset 预设（realtime/recent/standard/longterm/permanent），AI 无需理解衰减数学即可使用。"
            + "检索结果中返回 freshness、staleness、stalenessWarning 等指标。",
            "RAG平台HTTP接口文档（对外）.md", "§3.9.19 知识新鲜度衰减"),

        // ── 上下文窗口 ──
        cap("上下文窗口|context.?window|相邻.*chunk|前后.*分块|父块|parent.?block", "full_match", "分块上下文窗口",
            "v1.7 新增 contextWindow 参数（0-20），返回命中 chunk 的上下文文本拼接在 snippet 中。"
            + "v1.7.1 起默认按「同小节(sectionTitle)」展开：命中块带小节标题时，返回该标题下的全部分块（语义连贯，接近 parent-block）；"
            + "无小节标题时回退为命中块前后各 N 个相邻 chunk。以【命中分块 #N】/ [上下文分块 #N] 标记区分，不改变检索排序分数。",
            "RAG平台HTTP接口文档（对外）.md", "§3.9.21 contextWindow"),

        // ── 召回匹配原因 ──
        cap("匹配原因|match.?reason|召回.*来源|为什么.*召回", "full_match", "召回匹配原因",
            "v1.7 新增 resultView=structured 时返回 matchReasons，包含各召回源加权得分详情"
            + "（weight、weightedScore、hitCount、multiHitBonus），帮助理解为什么某个 chunk 被召回。",
            "RAG平台HTTP接口文档（对外）.md", "§3.9.22 matchReasons"),

        // ── 知识管理 ──
        cap("上传|upload|导入.*文档|文档.*上传", "full_match", "文档上传与解析",
            "支持单/批量文件上传、拖拽上传、进度展示、失败重试。支持 PDF/Word/Excel/Markdown/HTML/TXT 解析。"
            + "上传后自动触发 parse→chunk→embed→index 异步流程。",
            "RAG平台HTTP接口文档（对外）.md", "§3.3 文档处理"),
        cap("创建.*知识|写入.*知识|推送.*文本|api.*创建|create.*item", "full_match", "API 写入知识",
            "支持通过 API 推送文本创建知识对象。MCP: ragCreateTextItem，HTTP: POST /rag/items。"
            + "支持指定知识库、父文件夹、标签、内容类型（text/plain 或 text/markdown）。"
            + "创建后异步执行完整入库流程，可通过 ragGetItem 查询处理进度。",
            "RAG平台MCP接口文档（对外）.md", "§6.7 ragCreateTextItem"),
        cap("文件夹|目录|folder|directory|树|层级|面包屑", "full_match", "两级文件夹体系",
            "支持平台级文件夹（KB Folder，组织知识库）和知识库内文件夹（Item Folder，组织文档）两级体系。"
            + "支持多级嵌套、面包屑路径、按 parentId 过滤子对象。同时支持标签扁平分类。",
            "RAG平台MCP接口文档（对外）.md", "§3 知识组织方式"),
        cap("FAQ|问答对|常见问题", "full_match", "FAQ 管理",
            "支持 FAQ 的 CRUD 操作、按问答对切片、FAQ 特殊召回路由。",
            "RAG知识库表结构详细设计.md", "FAQ 相关"),

        // ── 知识库管理 ──
        cap("知识库.*列表|list.*kb|kb.*list|查询.*知识库", "full_match", "知识库列表查询",
            "MCP: ragListKbs 查询有权限的知识库列表。支持按状态（active/archived/disabled）和名称关键字筛选分页。"
            + "HTTP: GET /rag/kbs。非 admin 用户自动过滤 private/personal 类型。",
            "RAG平台MCP接口文档（对外）.md", "§6.5 ragListKbs"),
        cap("知识库.*创建|create.*kb|kb.*create", "partial_match", "知识库创建",
            "HTTP REST 接口已完整支持知识库 CRUD（POST /rag/kbs），但 MCP 侧 knowledge_base.create 尚未实现。"
            + "调用方可通过 HTTP API 创建知识库后再通过 MCP 使用。",
            "RAG平台功能实现状态详细清单.md", "§4.5 MCP knowledge_base.create"),

        // ── 问答能力 ──
        cap("问答|ask|LLM.*答|生成.*答案|chat", "partial_match", "LLM 问答",
            "一期已接通 LLM 服务和 ask 接口（HTTP POST /rag/ask + MCP reserved），"
            + "但完整问答编排（流式回答、多轮对话、prompt 模板管理等）规划在二期增强。"
            + "当前可通过 HTTP 接口进行基础问答。",
            "RAG平台功能实现状态详细清单.md", "§8.4 完整问答编排"),

        // ── MCP ──
        cap("MCP|model.*context.*protocol", "partial_match", "MCP 接入能力",
            "已提供 8 个 MCP 工具：ragSearch, ragGetItem, ragGetItemChunks, ragListKbs, ragListFolderItems, ragCreateTextItem, ragAsk, ragGetReply。"
            + "支持 Claude Desktop、Cursor、Codex CLI。管理类 MCP 工具（knowledge_base.create/update/delete、document.upload 等）尚未完全开放。",
            "RAG平台MCP接口文档（对外）.md", "§6 可用工具"),

        // ── 权限 ──
        cap("权限|鉴权|auth|登录|SSO|token|白名单", "full_match", "鉴权与权限",
            "支持本地账号登录（Sa-Token 会话）、团队级 API Key（sk-rag- 前缀）与 HS256 JWT 服务 Token 三种凭证；"
            + "跨系统请求由 CrossSystemAuthInterceptor 统一校验并注入身份，旧三段式简单 Token 已移除。"
            + "支持知识库/知识对象/FAQ 三级权限校验。"
            + "Bearer Token 格式：Authorization: Bearer sk-rag-xxx 或 Authorization: Bearer <HS256 JWT>",
            "跨系统身份传递与权限隔离设计方案.md", "§2 Token 格式"),

        // ── 数据同步 ──
        cap("飞书|feishu|Jira|jira|数据同步|外部.*同步|data.?source", "partial_match", "外部数据同步",
            "飞书/Jira/外部系统推送的同步连接器已实现但未充分测试，前端页面标注'即将上线'。"
            + "数据源配置接口（DataSourceController）和 sync 触发已就绪。",
            "RAG平台功能实现状态详细清单.md", "§6 数据同步能力"),

        // ── 未实现/二期能力 ──
        cap("OCR|扫描件|图片.*识别|图像.*识别", "gap", "扫描件 OCR",
            "一期预留了 OCR 任务位但未接入模型，规划在二期实现。",
            "RAG能力矩阵与分期落地清单.md", "§4 文档解析能力"),
        cap("流式|stream|SSE|streaming", "gap", "流式回答",
            "MCP knowledge.ask_stream 和流式回答规划在二期。一期 ask 接口仅支持同步返回。",
            "RAG平台功能实现状态详细清单.md", "§8.24 MCP knowledge.ask_stream"),
        cap("查询纠错|拼写.*纠错|spell|typo", "gap", "查询纠错",
            "规划在二期实现。一期查询处理含去噪和改写，但不含拼写纠错。",
            "RAG能力矩阵与分期落地清单.md", "§12 查询预处理能力"),
        cap("同义词|synonym|语义.*扩展", "gap", "同义词扩展",
            "规划在二期实现。一期底座预留了同义词扩展的开关位。",
            "RAG能力矩阵与分期落地清单.md", "§12 查询预处理能力"),
        cap("评测|evaluat|MRR|nDCG|效果.*评估", "gap", "评测体系",
            "评测体系（MRR/nDCG/召回贡献度/答案正确率/幻觉率等）规划在二期实现。一期已开始积累真实用户问题和检索标注。",
            "RAG能力矩阵与分期落地清单.md", "§16 评测与调优能力"),
        cap("灰度|灰度.*发布|canary|A/B|ab.*test|实验平台", "gap", "灰度发布与实验平台",
            "在线灰度索引版本切换规划在三期。参数灰度发布与版本对比、自动化调优与实验平台也在三期。",
            "RAG平台功能实现状态详细清单.md", "§9 三期计划功能"),
        cap("多轮|对话.*上下文|conversation|多轮.*拼接", "gap", "多轮对话上下文拼接",
            "规划在三期实现。一期问答为单轮模式。",
            "RAG能力矩阵与分期落地清单.md", "§12 查询预处理能力"),
        cap("备份|恢复|灾难.*恢复|disaster", "gap", "备份恢复自动化",
            "规划在二期实现。当前需人工操作。",
            "RAG能力矩阵与分期落地清单.md", "§19 稳定性/运维/安全能力矩阵"),
    };

    @Override
    public String supportedType() {
        return "capability_inquiry";
    }

    @Override
    public QuestionContext handle(QuestionContext ctx) {
        log.info("Processing capability_inquiry: {} from {}", ctx.getQuestionId(), ctx.getCallerSystem());

        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";

        // 合并问题和上下文进行匹配
        String fullText = question + " " + context;

        // 匹配所有相关能力
        List<CapabilityDef> matches = new ArrayList<>();
        for (CapabilityDef cap : CAPABILITIES) {
            if (matchesKeyword(fullText, cap.keywords)) {
                matches.add(cap);
            }
        }

        // 构建回复
        QuestionContext.Reply reply = new QuestionContext.Reply();

        if (matches.isEmpty()) {
            // 无匹配 — 该能力未被识别
            reply.setSummary("未在 RAG 平台能力矩阵中找到与「" + truncate(question, 80) + "」精确匹配的条目。");
            reply.setDetailedAnswer(buildNoMatchResponse(question));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("not_applicable");
            cm.setGapDescription("该能力不在已注册的能力关键词列表中，可能需要人工判断。");
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("请稍候，该问题将转人工处理", "能力矩阵中无匹配条目，RAG 平台团队将人工评估。", "small"),
                actionItem("或尝试重新描述问题", "用更具体的功能名称（如'标签过滤'、'新鲜度衰减'、'流式回答'）重新提问。", "zero")
            ));
        } else {
            // 有匹配 — 分类汇总
            boolean hasGap = matches.stream().anyMatch(m -> "gap".equals(m.level));
            boolean hasPartial = matches.stream().anyMatch(m -> "partial_match".equals(m.level));
            boolean allFull = matches.stream().allMatch(m -> "full_match".equals(m.level));

            if (allFull && matches.size() == 1) {
                // 单一完全匹配
                CapabilityDef m = matches.get(0);
                reply.setSummary("✅ RAG 平台已支持「" + m.featureName + "」。");
                reply.setDetailedAnswer(buildSingleFullMatch(m));
                QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
                cm.setLevel("full_match");
                cm.setMatchedFeatures(List.of(m.featureName));
                reply.setCapabilityMatch(cm);
                reply.setActionItems(m.actionItems != null ? m.actionItems : List.of(
                    actionItem("参考文档 " + m.docRef + " " + m.docSection, m.detail, "zero")
                ));
            } else if (allFull && matches.size() > 1) {
                // 多个完全匹配
                reply.setSummary("✅ RAG 平台已支持您询问的 " + matches.size() + " 项能力。");
                reply.setDetailedAnswer(buildMultiFullMatch(matches));
                QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
                cm.setLevel("full_match");
                cm.setMatchedFeatures(matches.stream().map(m -> m.featureName).toList());
                reply.setCapabilityMatch(cm);
                reply.setActionItems(buildActionItems(matches));
            } else {
                // 混合结果
                reply.setSummary(buildMixedSummary(matches));
                reply.setDetailedAnswer(buildMixedResponse(matches));
                QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
                if (hasGap && hasPartial) {
                    cm.setLevel("gap");
                } else if (hasPartial) {
                    cm.setLevel("partial_match");
                } else {
                    cm.setLevel("partial_match");
                }
                cm.setMatchedFeatures(matches.stream().filter(m -> "full_match".equals(m.level) || "partial_match".equals(m.level))
                    .map(m -> m.featureName).toList());
                cm.setGapDescription(matches.stream().filter(m -> "gap".equals(m.level))
                    .map(m -> m.featureName + "：规划在二/三期实现")
                    .reduce((a, b) -> a + "；" + b).orElse(null));
                reply.setCapabilityMatch(cm);
                reply.setActionItems(buildActionItems(matches));
            }

            // 构建参考文档
            reply.setReferences(buildReferences(matches));
        }

        reply.setFinal(true);
        reply.setReplyRound(1);
        reply.setRepliedAt(ISO_FORMATTER.format(Instant.now()));
        ctx.setReply(reply);
        return ctx;
    }

    // ── 内部方法 ──

    private boolean matchesKeyword(String text, String keywordPattern) {
        return Pattern.compile(keywordPattern, Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }

    private String buildNoMatchResponse(String question) {
        StringBuilder sb = new StringBuilder();
        sb.append("您的询问未命中 RAG 平台已知能力关键词。\n\n");
        sb.append("**RAG 平台目前已支持的主要能力**：\n\n");
        sb.append("| 领域 | 已支持 |\n");
        sb.append("|---|---|\n");
        sb.append("| 检索 | 语义/向量/BM25/标题/混合检索、ReRank、标签过滤、新鲜度衰减 |\n");
        sb.append("| 写入 | API 推送文本创建知识、文件上传、FAQ 管理 |\n");
        sb.append("| 组织 | 两级文件夹体系、标签分类 |\n");
        sb.append("| 鉴权 | Sa-Token + SSO + Bearer Token 三模式 |\n");
        sb.append("| MCP | 8 个工具（检索/查询/列表/创建/对齐通道） |\n");
        sb.append("| AI-to-AI | 需求对齐通道（ragAsk/ragGetReply） |\n\n");
        sb.append("**当前不支持的能力**（规划中）：\n\n");
        sb.append("- 流式回答（二期）\n");
        sb.append("- 查询纠错/同义词扩展（二期）\n");
        sb.append("- 评测体系 MRR/nDCG（二期）\n");
        sb.append("- 扫描件 OCR（二期）\n");
        sb.append("- 灰度发布/实验平台（三期）\n\n");
        sb.append("> 💡 如果您询问的能力不在此列，请通过 `feature_request` 类型提交需求。");
        return sb.toString();
    }

    private String buildSingleFullMatch(CapabilityDef m) {
        return "## " + m.featureName + "\n\n" + m.detail + "\n\n"
            + "📖 参考文档：**" + m.docRef + "** " + m.docSection + "\n\n"
            + "> ✅ 该能力已上线，可直接使用。如需用法示例，请通过 `usage_guide` 类型提交问题。";
    }

    private String buildMultiFullMatch(List<CapabilityDef> matches) {
        StringBuilder sb = new StringBuilder();
        sb.append("您询问的多项能力 RAG 平台均已支持：\n\n");
        for (CapabilityDef m : matches) {
            sb.append("### ").append(m.featureName).append("\n\n");
            sb.append(m.detail).append("\n\n");
            sb.append("📖 ").append(m.docRef).append(" ").append(m.docSection).append("\n\n");
        }
        return sb.toString();
    }

    private String buildMixedSummary(List<CapabilityDef> matches) {
        long full = matches.stream().filter(m -> "full_match".equals(m.level)).count();
        long partial = matches.stream().filter(m -> "partial_match".equals(m.level)).count();
        long gap = matches.stream().filter(m -> "gap".equals(m.level)).count();
        List<String> parts = new ArrayList<>();
        if (full > 0) parts.add(full + " 项已支持");
        if (partial > 0) parts.add(partial + " 项部分支持");
        if (gap > 0) parts.add(gap + " 项尚未实现");
        return "RAG 平台能力匹配结果：" + String.join("，", parts) + "。";
    }

    private String buildMixedResponse(List<CapabilityDef> matches) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 能力匹配分析\n\n");

        List<CapabilityDef> full = matches.stream().filter(m -> "full_match".equals(m.level)).toList();
        List<CapabilityDef> partial = matches.stream().filter(m -> "partial_match".equals(m.level)).toList();
        List<CapabilityDef> gaps = matches.stream().filter(m -> "gap".equals(m.level)).toList();

        if (!full.isEmpty()) {
            sb.append("### ✅ 已支持\n\n");
            for (CapabilityDef m : full) {
                sb.append("- **").append(m.featureName).append("**：").append(m.detail).append(" → ").append(m.docRef).append("\n");
            }
            sb.append("\n");
        }

        if (!partial.isEmpty()) {
            sb.append("### ⚠️ 部分支持\n\n");
            for (CapabilityDef m : partial) {
                sb.append("- **").append(m.featureName).append("**：").append(m.detail).append(" → ").append(m.docRef).append("\n");
            }
            sb.append("\n");
        }

        if (!gaps.isEmpty()) {
            sb.append("### ❌ 尚未实现\n\n");
            for (CapabilityDef m : gaps) {
                sb.append("- **").append(m.featureName).append("**：").append(m.detail).append("\n");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    private List<QuestionContext.ActionItem> buildActionItems(List<CapabilityDef> matches) {
        List<QuestionContext.ActionItem> items = new ArrayList<>();
        for (CapabilityDef m : matches) {
            if ("full_match".equals(m.level)) {
                items.add(actionItem("使用 " + m.featureName, "参考 " + m.docRef + " " + m.docSection + " 了解用法。", "zero"));
            } else if ("partial_match".equals(m.level)) {
                items.add(actionItem("评估 " + m.featureName + " 的当前可用性", m.detail, "small"));
            } else {
                items.add(actionItem("关注 " + m.featureName + " 的上线计划", m.detail, "medium"));
            }
        }
        if (items.size() > 5) {
            return items.subList(0, 5);
        }
        return items;
    }

    private List<QuestionContext.Reference> buildReferences(List<CapabilityDef> matches) {
        // 去重引用
        Map<String, QuestionContext.Reference> seen = new LinkedHashMap<>();
        for (CapabilityDef m : matches) {
            String key = m.docRef + "|" + m.docSection;
            if (!seen.containsKey(key)) {
                QuestionContext.Reference ref = new QuestionContext.Reference();
                ref.setDocName(m.docRef);
                ref.setSection(m.docSection);
                ref.setRelevance("high");
                seen.put(key, ref);
            }
        }
        return new ArrayList<>(seen.values());
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(truncate(detail, 200));
        item.setEffort(effort);
        return item;
    }

    // ── 能力定义 ──

    private static CapabilityDef cap(String keywords, String level, String featureName, String detail, String docRef, String docSection) {
        CapabilityDef def = new CapabilityDef();
        def.keywords = keywords;
        def.level = level;
        def.featureName = featureName;
        def.detail = detail;
        def.docRef = docRef;
        def.docSection = docSection;
        return def;
    }

    private static class CapabilityDef {
        String keywords;
        String level;       // full_match / partial_match / gap
        String featureName;
        String detail;
        String docRef;
        String docSection;
        List<QuestionContext.ActionItem> actionItems;
    }
}
