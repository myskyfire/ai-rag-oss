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
 * 替代方案咨询处理器 — "没有 X 功能，怎么实现 Y？"
 *
 * <p>当调用方发现 RAG 平台缺失某个能力时，提供可行的替代方案或变通办法。
 * 内容来源于已知的 GAP 替代方案和 RAG 平台能力组合建议。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class AlternativeInquiryHandler implements QuestionHandler {

    private static final Logger log = LoggerFactory.getLogger(AlternativeInquiryHandler.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── 缺失能力 → 替代方案映射 ──

    private static final AlternativeDef[] ALTERNATIVES = {
        // ── 流式回答 ──
        alt("流式|stream|SSE|streaming|实时.*回答",
            "流式回答 / SSE",
            "当前 RAG 平台不支持流式回答，但您可以通过以下方式实现类似效果：\n\n"
            + "### 方案一：分段检索 + 自行构建回答\n"
            + "1. 使用 `ragSearch` 检索相关 chunk，设置较大的 topK（如 20-30）\n"
            + "2. 在调用方侧使用自己的 LLM 基于检索结果生成回答\n"
            + "3. 调用方可以控制流式输出\n\n"
            + "### 方案二：同步 ask + 大超时\n"
            + "1. 使用 `ragAsk`（MCP 问答工具）或 HTTP `POST /rag/ask`\n"
            + "2. 设置较大的 HTTP 超时（如 60s）\n"
            + "3. 虽然不是真正的流式，但在大多数场景下可满足需求\n\n"
            + "### 方案三：等待二期上线\n"
            + "- `knowledge.ask_stream` 规划在二期实现\n"
            + "- 届时将支持 SSE 流式回答，包含 token-by-token 输出",
            "medium",
            List.of("capability_inquiry", "feature_request")),

        // ── 扫描件 OCR ──
        alt("OCR|扫描件|图片.*识别|图像.*文字|拍照.*识别",
            "扫描件 OCR",
            "当前 RAG 平台不支持扫描件 OCR，但您可以通过以下方式将扫描件内容纳入知识库：\n\n"
            + "### 方案一：外部 OCR 预处理\n"
            + "1. 使用外部 OCR 服务（如 Tesseract、百度 OCR、阿里 OCR）提取扫描件文字\n"
            + "2. 将提取的文字整理为 Markdown 格式\n"
            + "3. 通过 `ragCreateTextItem`（MCP）或 `POST /rag/items`（HTTP）推送到 RAG\n\n"
            + "### 方案二：手动标注\n"
            + "1. 为扫描件编写摘要或关键信息描述\n"
            + "2. 创建为 text/markdown 类型的知识对象\n"
            + "3. 在 extAttrs 中标记来源（如 `sourceType: scanned_doc`）\n\n"
            + "### 方案三：等待二期上线\n"
            + "- OCR 任务位已在一期预留，规划在二期接入 OCR 模型\n"
            + "- 届时上传扫描件后将自动 OCR 识别并入库",
            "medium",
            List.of("feature_request")),

        // ── 多轮对话 ──
        alt("多轮|对话.*上下文|conversation|多轮.*拼接|上下文.*拼接",
            "多轮对话上下文拼接",
            "当前 RAG 平台不支持多轮对话上下文自动拼接，但您可以通过以下方式模拟：\n\n"
            + "### 方案一：调用方维护对话历史\n"
            + "1. 在调用方侧维护对话历史（最近的 N 轮问答）\n"
            + "2. 每次检索前，将对话历史摘要拼入 query\n"
            + "3. 示例：`query: \"<对话历史摘要>\\n当前问题：如何升级固件？\"`\n\n"
            + "### 方案二：使用 extAttrs 传递上下文\n"
            + "1. 将上下文信息放入 extAttrs 扩展字段\n"
            + "2. 结合 filters 过滤特定场景的知识\n\n"
            + "### 方案三：使用 AI-to-AI 对齐通道\n"
            + "1. 通过 `ragAsk` + `followUpTo` 实现追问机制（最多 2 轮）\n"
            + "2. 虽然不能自动拼接上下文，但可以关联相关问题",
            "medium",
            List.of("capability_inquiry", "feature_request")),

        // ── 评测体系 ──
        alt("评测|evaluat|MRR|nDCG|效果.*评估|测评",
            "评测体系",
            "当前 RAG 平台没有自动评测体系，但您可以通过以下方式自行评估：\n\n"
            + "### 方案一：积累标注数据\n"
            + "1. 记录每次检索请求和返回结果\n"
            + "2. 通过 `log_feedback` 表记录用户反馈\n"
            + "3. 人工标注部分检索结果的相关性（relevant/not_relevant）\n"
            + "4. 积累足够数据后自行计算 MRR、nDCG 等指标\n\n"
            + "### 方案二：人工对比评估\n"
            + "1. 准备一组标准测试问题（如 20-50 个真实场景问题）\n"
            + "2. 人工评估每次检索返回的 top-5 结果的相关性\n"
            + "3. 定期（如每月）重复评估，追踪质量变化趋势\n"
            + "4. 为二期评测体系建设积累需求",
            "small",
            List.of("feature_request")),

        // ── 查询纠错 ──
        alt("查询纠错|拼写.*纠错|spell|typo|纠错",
            "查询纠错",
            "当前 RAG 平台不含查询拼写纠错，但您可以通过以下方式解决：\n\n"
            + "### 方案一：调用方预处理\n"
            + "1. 在提交查询前，调用方使用 LLM 或拼写检查库做一层纠正\n"
            + "2. 例如先让 LLM 对 query 做一次\"纠正拼写错误，保持语义不变\"的改写\n"
            + "3. 将纠正后的 query 传给 RAG 检索\n\n"
            + "### 方案二：利用 rewrite 能力\n"
            + "1. RAG 一期已支持 query rewrite（查询改写）\n"
            + "2. rewrite 主要做语义展开和去噪，可间接缓解部分拼写错误的影响\n"
            + "3. 检索时确保 needRewrite=true（默认开启）\n\n"
            + "### 方案三：多次检索 + 投票\n"
            + "1. 对可能的拼写变体各检索一次\n"
            + "2. 合并去重后取得分最高的结果",
            "small",
            List.of("capability_inquiry")),

        // ── MCP 知识库管理 ──
        alt("MCP.*创建.*知识库|MCP.*管理.*知识库|MCP.*kb.*create|MCP.*kb.*delete",
            "MCP 知识库管理",
            "MCP 侧暂不支持知识库的创建/更新/删除，但您可以通过以下方式解决：\n\n"
            + "### 方案一：HTTP REST 创建 + MCP 使用\n"
            + "1. 通过 HTTP `POST /rag/kbs` 创建知识库\n"
            + "2. 创建完成后在 MCP 侧通过 `ragListKbs` 获取 kbId\n"
            + "3. 后续通过 MCP 进行检索、列表查询等操作\n\n"
            + "### 方案二：使用现有知识库\n"
            + "1. 通过 `ragListKbs` 查询已有知识库\n"
            + "2. 向现有知识库中写入知识对象（`ragCreateTextItem` 已支持）\n\n"
            + "### 示例 — HTTP 创建知识库\n"
            + "```\nPOST /rag/kbs\nAuthorization: Bearer aiops:zhangsan:2\nContent-Type: application/json\n\n"
            + "{\"name\": \"AI-OPS 知识库\", \"code\": \"aiops_kb\", \"description\": \"...\"}\n```",
            "medium",
            List.of("usage_guide", "feature_request")),

        // ── MCP 文档上传 ──
        alt("MCP.*上传|MCP.*upload|MCP.*文档|MCP.*document",
            "MCP 文档上传",
            "MCP 侧暂不支持文档上传（document.upload），但您可以通过以下方式推送内容：\n\n"
            + "### 方案一：用 ragCreateTextItem 推送文本\n"
            + "1. 使用 MCP `ragCreateTextItem` 直接推送文本内容（text/plain 或 text/markdown）\n"
            + "2. 支持指定知识库、文件夹、标签、extAttrs\n"
            + "3. 这是 MCP 侧推荐的写入方式\n\n"
            + "### 方案二：HTTP 文件上传 + MCP 查询\n"
            + "1. 通过 HTTP `POST /rag/items/upload` 上传文件\n"
            + "2. 上传后通过 MCP `ragGetItem` 查询处理进度\n"
            + "3. 文件处理完成后即可通过 MCP 检索",
            "small",
            List.of("usage_guide", "feature_request")),

        // ── 灰度发布 ──
        alt("灰度|灰度.*发布|canary|A/B|ab.*test|实验",
            "灰度发布 / A/B 实验",
            "当前 RAG 平台不支持在线灰度发布和 A/B 实验，但您可以通过以下方式模拟：\n\n"
            + "### 方案一：独立测试知识库\n"
            + "1. 创建独立的测试知识库（如 `aiops_kb_test`）\n"
            + "2. 在测试库中配置不同的检索参数（embedding 模型、chunk 策略等）\n"
            + "3. 对比生产库和测试库对同一批 query 的检索效果\n\n"
            + "### 方案二：手动 A/B 对比\n"
            + "1. 准备两组不同的检索参数\n"
            + "2. 对相同 query 分别发起检索\n"
            + "3. 人工对比 top-K 结果的相关性\n"
            + "4. 选择表现更好的参数配置更新到生产知识库\n\n"
            + "### 方案三：等待三期上线\n"
            + "- 灰度索引版本切换和实验平台规划在三期实现",
            "large",
            List.of("feature_request")),

        // ── 通用：没有匹配的替代方案 ──
    };

    @Override
    public String supportedType() {
        return "alternative_inquiry";
    }

    @Override
    public QuestionContext handle(QuestionContext ctx) {
        log.info("Processing alternative_inquiry: {} from {}", ctx.getQuestionId(), ctx.getCallerSystem());

        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";
        String fullText = question + " " + context;

        // 匹配替代方案
        AlternativeDef matched = null;
        for (AlternativeDef a : ALTERNATIVES) {
            if (Pattern.compile(a.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                matched = a;
                break;
            }
        }

        QuestionContext.Reply reply = new QuestionContext.Reply();

        if (matched == null) {
            // 无预定义替代方案 — 给出通用建议
            reply.setSummary("未找到与「" + truncate(question, 80) + "」匹配的预定义替代方案。");
            reply.setDetailedAnswer(buildGeneralAlternativeResponse(question));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("gap");
            cm.setGapDescription("该能力的替代方案未在预定义列表中，建议先确认能力状态再探索替代方案。");
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("先确认能力状态", "通过 capability_inquiry 类型确认该能力是否真的缺失。", "zero"),
                actionItem("提交 feature_request", "如果确实缺失且无替代方案，提交功能需求。", "small"),
                actionItem("人工咨询", "联系 RAG 平台团队讨论定制化方案。", "medium")
            ));
        } else {
            reply.setSummary("💡 针对「" + matched.gapName + "」的替代方案（工作量：" + matched.effort + "）");
            reply.setDetailedAnswer(
                "## 替代方案：实现「" + matched.gapName + "」效果\n\n"
                + matched.solution + "\n\n"
                + "---\n"
                + "> 💡 本方案为变通办法，如需原生支持，请通过 `feature_request` 类型提交需求。\n"
                + "> 相关的问题类型建议：" + String.join("、", matched.relatedTypes));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("gap");
            cm.setGapDescription(matched.gapName + "：当前不支持，但有以下替代方案（工作量 " + matched.effort + "）");
            cm.setMatchedFeatures(List.of(matched.gapName + "（替代方案）"));
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("尝试替代方案", matched.solution, matched.effort),
                actionItem("提交 feature_request", "如替代方案不可行，通过 feature_request 类型提交原生支持需求。", "small")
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

    private String buildGeneralAlternativeResponse(String question) {
        return "您询问的功能替代方案不在预定义列表中。以下是通用替代方案探索流程：\n\n"
            + "### 第一步：确认能力状态\n"
            + "通过 `capability_inquiry` 类型确认该能力是真的缺失、部分支持、还是已完整支持。\n\n"
            + "### 第二步：探索已有能力的组合\n"
            + "RAG 平台已支持的核心能力：\n"
            + "- **检索**：ragSearch（语义/关键词/标题/混合）\n"
            + "- **写入**：ragCreateTextItem（文本推送）\n"
            + "- **查询**：ragGetItem、ragGetItemChunks、ragListKbs、ragListFolderItems\n"
            + "- **问答**：ragAsk（LLM 问答）\n"
            + "- **对齐**：ragAsk/ragGetReply（需求对齐通道）\n"
            + "- **过滤**：标签、知识类型、extAttrs 白名单字段\n"
            + "- **排序**：新鲜度衰减、ReRank 重排序、自定义权重\n\n"
            + "### 第三步：提交需求\n"
            + "如果确实无法通过组合现有能力实现，请通过 `feature_request` 类型提交详细需求。\n\n"
            + "### 第四步：人工咨询\n"
            + "联系 RAG 平台团队，讨论是否有定制化方案或在排期中的功能。";
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(detail.length() > 200 ? detail.substring(0, 197) + "…" : detail);
        item.setEffort(effort);
        return item;
    }

    private static AlternativeDef alt(String keywords, String gapName, String solution,
                                       String effort, List<String> relatedTypes) {
        AlternativeDef def = new AlternativeDef();
        def.keywords = keywords;
        def.gapName = gapName;
        def.solution = solution;
        def.effort = effort;
        def.relatedTypes = relatedTypes;
        return def;
    }

    private static class AlternativeDef {
        String keywords;
        String gapName;
        String solution;
        String effort;       // zero / small / medium / large
        List<String> relatedTypes;
    }
}
