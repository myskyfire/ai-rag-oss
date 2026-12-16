package com.airag.application.qa.handler;

import com.airag.application.qa.QuestionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * GAP 确认处理器 — "RAG 是不是不支持 YYY？"
 *
 * <p>调用方怀疑某个功能缺失时，确认该能力是否存在 GAP。
 * 如果确实未实现，给出替代方案或规划时间线；如果已支持，纠正调用方的误解。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class GapConfirmationHandler implements QuestionHandler {

    private static final Logger log = LoggerFactory.getLogger(GapConfirmationHandler.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── GAP 能力映射：关键词 → { featureName, isGap, detail, workaround, timeline }
    // isGap=true 表示确实有 gap；isGap=false 表示调用方误以为缺失但实际已支持

    private static final GapDef[] KNOWN_GAPS = {
        // ── 确实有 GAP 的能力 ──
        gap("流式|stream|SSE|streaming", true,
            "流式回答 / SSE", "当前确实不支持",
            "MCP knowledge.ask_stream 和流式回答规划在二期。一期 ask 接口仅支持同步返回。"
            + "可暂时使用同步 ragAsk 接口并设置较大的 timeout，或分段调用 ragSearch 获取检索结果自行构建回答。",
            "二期（约 Q3-Q4 2026）"),
        gap("OCR|扫描件|图片.*识别|图像.*识别", true,
            "扫描件 OCR", "当前确实不支持",
            "一期预留了 OCR 任务位但未接入模型。可暂时将扫描件手动提取文字后用 ragCreateTextItem 入库，"
            + "或配合外部 OCR 服务将提取文本作为 Markdown 知识对象推送到 RAG。",
            "二期（约 Q3-Q4 2026）"),
        gap("查询纠错|拼写.*纠错|spell|typo", true,
            "查询纠错", "当前确实不支持",
            "一期查询处理含去噪和改写（rewrite），但不含拼写纠错。"
            + "建议调用方在提交查询前自行做一层拼写检查，或利用 LLM 在检索前对 query 做纠正。",
            "二期（约 Q3-Q4 2026）"),
        gap("同义词|synonym|语义.*扩展", true,
            "同义词扩展", "当前确实不支持",
            "一期底座预留了同义词扩展的开关位但未实现。"
            + "可暂时在查询前手动扩展同义词后多次检索，或通过 extAttrs 自定义字段实现简单的别名映射。",
            "二期（约 Q3-Q4 2026）"),
        gap("评测|evaluat|MRR|nDCG|效果.*评估", true,
            "评测体系", "当前确实不支持",
            "评测体系（MRR/nDCG/召回贡献度/答案正确率/幻觉率等）规划在二期。"
            + "可暂时通过记录检索请求和反馈日志（log_feedback 表）积累标注数据，为后续评测做准备。",
            "二期（约 Q3-Q4 2026）"),
        gap("灰度|灰度.*发布|canary|A/B|ab.*test|实验平台", true,
            "灰度发布与实验平台", "当前确实不支持",
            "在线灰度索引版本切换和参数灰度发布规划在三期。"
            + "可暂时通过创建独立的测试知识库来模拟不同配置的对比实验。",
            "三期（时间待定）"),
        gap("多轮|对话.*上下文|conversation|多轮.*拼接", true,
            "多轮对话上下文拼接", "当前确实不支持",
            "规划在三期实现。一期问答为单轮模式。"
            + "可暂时在调用方侧维护对话历史，每次检索时将历史摘要拼入 query 实现伪多轮效果。",
            "三期（时间待定）"),
        gap("备份|恢复|灾难.*恢复|disaster", true,
            "备份恢复自动化", "当前确实不支持",
            "规划在二期实现。当前需人工操作数据库备份和索引重建。",
            "二期（约 Q3-Q4 2026）"),

        // ── MCP 管理类 GAP ──
        gap("MCP.*创建.*知识库|MCP.*create.*kb|MCP.*知识库.*创建", true,
            "MCP knowledge_base.create", "当前确实不支持",
            "HTTP REST 接口已完整支持知识库 CRUD（POST /rag/kbs），但 MCP 侧 knowledge_base.create 尚未实现。"
            + "调用方可通过 HTTP API 创建知识库后再通过 MCP 使用。",
            "待排期"),
        gap("MCP.*上传|MCP.*upload|MCP.*document", true,
            "MCP 文档管理（upload/list/delete）", "当前确实不支持",
            "MCP 侧 document.upload/list/delete 等管理工具尚未实现。"
            + "可暂时通过 HTTP REST 接口管理文档，MCP 用于检索和问答。"
            + "或使用 MCP ragCreateTextItem 直接推送文本内容。",
            "待排期"),

        // ── 调用方误以为缺失但实际已支持 ──
        gap("新鲜度|freshness|衰减|decay|时效|过期|过时", false,
            "知识新鲜度衰减", "已完整支持（v1.6）",
            "v1.6 已实现知识新鲜度衰减，支持 5 种衰减模型 + freshnessPreset 预设。"
            + "详情：freshnessPreset 可选 realtime/recent/standard/longterm/permanent，"
            + "或在 extAttrs 中自定义 decayModel/decayHalfLifeDays/initialConfidence。",
            "已上线"),
        gap("上下文窗口|context.?window|相邻.*chunk", false,
            "分块上下文窗口", "已完整支持（v1.7）",
            "v1.7 新增 contextWindow 参数（0-20），返回命中 chunk 前后的相邻 chunk 文本。",
            "已上线"),
        gap("匹配原因|match.?reason|召回.*来源", false,
            "召回匹配原因", "已完整支持（v1.7）",
            "v1.7 resultView=structured 时返回 matchReasons 详情。",
            "已上线"),
        gap("标签|tag|分类.*过滤", false,
            "标签过滤检索", "已完整支持",
            "filters.tags 支持按标签过滤检索结果，标签体系通过 kb_tag 表管理。",
            "已上线"),
        gap("文件夹|目录|folder|面包屑", false,
            "两级文件夹体系", "已完整支持",
            "支持平台级文件夹（KB Folder）和知识库内文件夹（Item Folder）两级体系。",
            "已上线"),
    };

    @Override
    public String supportedType() {
        return "gap_confirmation";
    }

    @Override
    public QuestionContext handle(QuestionContext ctx) {
        log.info("Processing gap_confirmation: {} from {}", ctx.getQuestionId(), ctx.getCallerSystem());

        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";
        String fullText = question + " " + context;

        // 匹配已知 GAP
        GapDef matched = null;
        for (GapDef g : KNOWN_GAPS) {
            if (Pattern.compile(g.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                matched = g;
                break;
            }
        }

        QuestionContext.Reply reply = new QuestionContext.Reply();

        if (matched == null) {
            reply.setSummary("未在 RAG 平台已知 GAP 列表中匹配到「" + truncate(question, 80) + "」。");
            reply.setDetailedAnswer(
                "您询问的能力不在已知 GAP 列表中。\n\n"
                + "**可能的情况**：\n"
                + "1. 该能力已完整支持 — 请通过 `capability_inquiry` 类型重新确认\n"
                + "2. 该能力确实缺失但尚未记录 — 请通过 `feature_request` 类型提交需求\n\n"
                + "> 💡 建议先用 `capability_inquiry` 确认该能力是否存在，或用更具体的功能名称重新提问。");
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("not_applicable");
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("通过 capability_inquiry 确认能力状态", "用功能名重新发起能力询问。", "zero"),
                actionItem("或通过 feature_request 提交需求", "如果确实缺失且无记录，提交功能需求。", "small")
            ));
        } else if (matched.isGap) {
            // 确实有 GAP
            reply.setSummary("⚠️ RAG 平台确实尚未支持「" + matched.featureName + "」。");
            reply.setDetailedAnswer(
                "## " + matched.featureName + " — 暂无此能力\n\n"
                + "**当前状态**：" + matched.detail + "\n\n"
                + "**替代方案**：\n\n" + matched.workaround + "\n\n"
                + "**预计上线时间**：" + matched.timeline + "\n\n"
                + "> ⚠️ 如果您的场景对时间要求紧迫，请通过 `feature_request` 类型提交需求，我们会优先评估。");
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("gap");
            cm.setGapDescription(matched.featureName + "：" + matched.detail);
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("采用替代方案", matched.workaround, "medium"),
                actionItem("提交 feature_request 加速排期", "如果替代方案不可行，通过 feature_request 类型提交详细需求。", "small")
            ));
        } else {
            // 调用方误以为缺失但实际已支持
            reply.setSummary("✅ 好消息！RAG 平台已支持「" + matched.featureName + "」，并非缺失能力。");
            reply.setDetailedAnswer(
                "## " + matched.featureName + " — 已支持\n\n"
                + "**当前状态**：" + matched.detail + "\n\n"
                + "**详情**：\n\n" + matched.workaround + "\n\n"
                + "> ✅ 该能力已上线（" + matched.timeline + "），可直接使用。如需用法示例，请通过 `usage_guide` 类型提交问题。");
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("full_match");
            cm.setMatchedFeatures(List.of(matched.featureName));
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("使用 " + matched.featureName, "该能力已可用，请通过 usage_guide 类型获取具体用法。", "zero")
            ));
        }

        reply.setFinal(true);
        reply.setReplyRound(1);
        reply.setRepliedAt(ISO_FORMATTER.format(Instant.now()));
        ctx.setReply(reply);
        return ctx;
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(detail.length() > 200 ? detail.substring(0, 197) + "…" : detail);
        item.setEffort(effort);
        return item;
    }

    private static GapDef gap(String keywords, boolean isGap, String featureName, String detail,
                               String workaround, String timeline) {
        GapDef def = new GapDef();
        def.keywords = keywords;
        def.isGap = isGap;
        def.featureName = featureName;
        def.detail = detail;
        def.workaround = workaround;
        def.timeline = timeline;
        return def;
    }

    private static class GapDef {
        String keywords;
        boolean isGap;
        String featureName;
        String detail;
        String workaround;
        String timeline;
    }
}
