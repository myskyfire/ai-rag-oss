package com.airag.application.qa.handler;

import com.airag.application.qa.QuestionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 功能需求处理器 — "希望 RAG 新增 WWW 能力"
 *
 * <p>接收调用方 A 提出的功能需求，评估其与现有规划的匹配度（是否已在二期/三期规划中），
 * 生成优先级建议和预期时间线。需求记录在 reply 中供后续人工审核。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class FeatureRequestHandler implements QuestionHandler {

    private static final Logger log = LoggerFactory.getLogger(FeatureRequestHandler.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── 已知需求关键词 → 规划状态映射 ──
    // 用于判断调用方的需求是否已经在规划中

    private static final PlannedFeatureDef[] PLANNED_FEATURES = {
        planned("流式|stream|SSE|streaming|实时.*回答", "流式回答 / SSE",
            "二期", "已规划", "Q3-Q4 2026",
            "MCP knowledge.ask_stream 和流式回答已在二期规划中。"
            + "一期 ask 接口已接线但仅支持同步返回。",
            "high", "提升用户体验的关键能力，支持 token-by-token 流式输出"),
        planned("OCR|扫描件|图片.*识别|图像.*识别", "扫描件 OCR",
            "二期", "已规划", "Q3-Q4 2026",
            "一期已预留 OCR 任务位，待接入 OCR 模型。"
            + "接入后将支持扫描件/图片的文字识别和自动入库。",
            "medium", "对纸质文档数字化场景至关重要"),
        planned("查询纠错|拼写.*纠错|spell|typo", "查询纠错",
            "二期", "已规划", "Q3-Q4 2026",
            "一期查询处理含去噪和改写，但不含拼写纠错。",
            "medium", "减少因拼写错误导致的召回失败"),
        planned("同义词|synonym|语义.*扩展", "同义词扩展",
            "二期", "已规划", "Q3-Q4 2026",
            "一期底座预留了同义词扩展的开关位。",
            "medium", "提升召回覆盖率"),
        planned("评测|evaluat|MRR|nDCG|效果.*评估", "评测体系",
            "二期", "已规划", "Q3-Q4 2026",
            "评测体系（MRR/nDCG/召回贡献度/答案正确率/幻觉率等）规划在二期。",
            "high", "没有评测体系就无法量化改进效果"),
        planned("备份|恢复|灾难.*恢复|disaster|容灾", "备份恢复自动化",
            "二期", "已规划", "Q3-Q4 2026",
            "当前需人工操作数据库备份和索引重建。",
            "high", "生产环境必备的运维能力"),
        planned("RabbitMQ|MQ|消息队列|异步.*任务", "RabbitMQ 任务队列",
            "二期", "已规划", "Q3-Q4 2026",
            "替换当前轮询 + HTTP 通知的任务触发机制。"
            + "RAG二期MQ迁移方案与改造评估.md 已完成设计。",
            "medium", "提升任务触发的可靠性和实时性"),
        planned("prompt.*模板|prompt.*管理|模板.*管理", "Prompt 模板管理",
            "二期", "已规划", "Q3-Q4 2026",
            "规划在二期实现，支持问答 prompt 模板的可视化管理和版本控制。",
            "low", "初期可用代码中的默认 prompt"),
        planned("灰度|灰度.*发布|canary|A/B|ab.*test|实验平台", "灰度发布与实验平台",
            "三期", "已规划", "时间待定",
            "在线灰度索引版本切换、参数灰度发布与版本对比、自动化调优与实验平台规划在三期。",
            "low", "三期的重点能力"),
        planned("多轮.*对话|conversation.*context|对话.*上下文", "多轮对话上下文拼接",
            "三期", "已规划", "时间待定",
            "规划在三期实现。一期问答为单轮模式。",
            "medium", "对复杂问答场景很重要"),
        planned("Java.*替换.*Python|Java.*全量|全量.*Java|全部.*Java", "Java 全量替换 Python Worker",
            "三期", "已规划", "时间待定",
            "规划在三期实现。将 Python 侧的处理逻辑（解析、向量化、检索）全量迁移到 Java。",
            "low", "架构统一的长远目标"),
    };

    @Override
    public String supportedType() {
        return "feature_request";
    }

    @Override
    public QuestionContext handle(QuestionContext ctx) {
        log.info("Processing feature_request: {} from {}", ctx.getQuestionId(), ctx.getCallerSystem());

        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";
        String fullText = question + " " + context;

        // 检查是否已在规划中
        PlannedFeatureDef planned = null;
        for (PlannedFeatureDef pf : PLANNED_FEATURES) {
            if (Pattern.compile(pf.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                planned = pf;
                break;
            }
        }

        QuestionContext.Reply reply = new QuestionContext.Reply();

        if (planned != null) {
            // 需求已在规划中
            reply.setSummary("📋 您的需求「" + planned.featureName + "」已在 RAG 平台 " + planned.phase + " 规划中！");
            reply.setDetailedAnswer(buildPlannedResponse(planned, question));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("partial_match");
            cm.setMatchedFeatures(List.of(planned.featureName + "（已规划）"));
            cm.setGapDescription(planned.featureName + "：当前未实现，已纳入 " + planned.phase + " 规划，预计 " + planned.timeline);
            reply.setCapabilityMatch(cm);

            List<QuestionContext.ActionItem> items = new ArrayList<>();
            items.add(actionItem("等待 " + planned.phase + " 上线", "该需求已规划，预计 " + planned.timeline + "。", "zero"));
            if ("high".equals(planned.priority)) {
                items.add(actionItem("可以通过 feature_request 标记为 urgent 加速", "该需求优先级为 high，如需加速请标记为 urgent 并联系 RAG 团队。", "small"));
            }
            items.add(actionItem("查阅已有替代方案", "通过 alternative_inquiry 类型查询当前可行的变通办法。", "zero"));
            reply.setActionItems(items);
        } else {
            // 新需求 — 不在已知规划中
            reply.setSummary("📝 已收到您的功能需求「" + truncate(question, 80) + "」，已记录待评估。");
            reply.setDetailedAnswer(buildNewRequestResponse(question, ctx.getCallerSystem()));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("gap");
            cm.setGapDescription("该需求未在现有规划中，需要 RAG 平台团队评估后确认优先级和时间线。");
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("需求已记录，等待评估", "RAG 平台团队将评估该需求的可行性和优先级。", "medium"),
                actionItem("补充需求细节", "如果方便，请补充更详细的场景描述和优先级理由，帮助我们更好地评估。", "small")
            ));
        }

        // 构建人类审核信息
        QuestionContext.HumanReview review = new QuestionContext.HumanReview();
        review.setNeeded(true);
        review.setReason(planned != null
            ? "需求已在 " + planned.phase + " 规划中，建议人工确认是否满足调用方的时间要求"
            : "新需求不在现有规划中，需人工评估可行性、优先级和排期");
        review.setSuggestedAction(planned != null
            ? "确认 " + planned.featureName + " 的 " + planned.phase + " 规划时间线是否满足 " + ctx.getCallerSystem() + " 的要求"
            : "评估 " + ctx.getCallerSystem() + " 的功能需求，确认是否纳入后续版本规划");
        ctx.setHumanReview(review);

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

    private String buildPlannedResponse(PlannedFeatureDef pf, String question) {
        return "## 功能需求评估：" + pf.featureName + "\n\n"
            + "**状态**：✅ 已在规划中\n\n"
            + "| 项目 | 内容 |\n"
            + "|---|---|\n"
            + "| 所属分期 | " + pf.phase + " |\n"
            + "| 规划状态 | " + pf.status + " |\n"
            + "| 预计上线 | " + pf.timeline + " |\n"
            + "| 优先级 | " + pf.priority + " |\n\n"
            + "**当前进展**：\n\n" + pf.progress + "\n\n"
            + "**优先级理由**：\n\n" + pf.rationale + "\n\n"
            + "**您的原始需求**：\n\n> " + truncate(question, 500) + "\n\n"
            + "---\n"
            + "> 📋 该需求已纳入 RAG 平台规划，无需重复提交。"
            + "如果对时间线有特殊要求，请通过 `alternative_inquiry` 类型查询当前可行的变通办法。";
    }

    private String buildNewRequestResponse(String question, String callerSystem) {
        return "## 新功能需求记录\n\n"
            + "感谢您的反馈！以下是需求记录摘要：\n\n"
            + "| 项目 | 内容 |\n"
            + "|---|---|\n"
            + "| 来源系统 | " + callerSystem + " |\n"
            + "| 需求描述 | " + truncate(question, 200) + " |\n"
            + "| 接收时间 | " + ISO_FORMATTER.format(Instant.now()) + " |\n"
            + "| 当前状态 | 待人工评估 |\n\n"
            + "**后续流程**：\n\n"
            + "1. RAG 平台团队将评估该需求的可行性和优先级\n"
            + "2. 评估结果将更新到此问题的回复中\n"
            + "3. 您可以通过 `ragGetReply` 查询评估进展\n\n"
            + "**RAG 平台已规划的能力**（供参考）：\n\n"
            + "| 分期 | 规划内容 |\n"
            + "|---|---|\n"
            + "| 二期 | 流式回答、扫描件 OCR、查询纠错、同义词扩展、评测体系、备份恢复、RabbitMQ 任务队列、Prompt 模板管理 |\n"
            + "| 三期 | 灰度发布与实验平台、多轮对话、Java 全量替换 Python、自动化调优、运营看板 |\n\n"
            + "> 💡 如果您的需求与以上规划重叠，说明可能已被覆盖，可以通过 `capability_inquiry` 进一步确认。";
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(detail.length() > 200 ? detail.substring(0, 197) + "…" : detail);
        item.setEffort(effort);
        return item;
    }

    private static PlannedFeatureDef planned(String keywords, String featureName, String phase,
                                              String status, String timeline, String progress,
                                              String priority, String rationale) {
        PlannedFeatureDef def = new PlannedFeatureDef();
        def.keywords = keywords;
        def.featureName = featureName;
        def.phase = phase;
        def.status = status;
        def.timeline = timeline;
        def.progress = progress;
        def.priority = priority;
        def.rationale = rationale;
        return def;
    }

    private static class PlannedFeatureDef {
        String keywords;
        String featureName;
        String phase;        // 一期/二期/三期
        String status;       // 已规划/进行中
        String timeline;     // 预计上线时间
        String progress;     // 当前进展描述
        String priority;     // high/medium/low
        String rationale;    // 优先级理由
    }
}
