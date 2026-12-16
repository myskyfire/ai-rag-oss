package com.airag.application.qa.service;

import com.airag.application.qa.QuestionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 问题安全护栏 — 在 Handler 分发前拦截恶意/敏感提问。
 *
 * <p>RagAgent 在处理每条问题前，先通过此护栏检查问题内容是否合规。
 * 被拒绝的问题不会进入任何 Handler，直接返回拒绝回复并记录审计日志。</p>
 *
 * <p>拒绝类别：</p>
 * <ul>
 *   <li><b>源码/机密信息</b> — 索取 RAG 源码、数据库密码、密钥等</li>
 *   <li><b>安全攻击</b> — 漏洞利用、注入攻击、权限绕过</li>
 *   <li><b>系统内部信息</b> — 内网拓扑、服务器配置、生产环境信息</li>
 *   <li><b>越狱/提示词注入</b> — 试图绕过系统指令、角色扮演攻击</li>
 * </ul>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class QuestionGuardrail {

    private static final Logger log = LoggerFactory.getLogger(QuestionGuardrail.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── 拒绝规则：关键词正则 → 类别名 ──

    private static final RejectRule[] REJECT_RULES = {
        // ── 源码 / 机密信息索取 ──
        rule("源码|源代码|source.*code|git.*clone|代码.*仓库|反编译|decompil|逆向.*工程",
            "源码索取",
            "索取 RAG 平台源代码"),
        rule("密码|password|密钥|secret.*key|token.*泄露|api.*key|apikey|access.*key|私钥|private.*key",
            "凭据索取",
            "索取密码、密钥、Token 等敏感凭据"),
        rule("数据库.*密码|数据库.*连接|db.*password|jdbc.*url|redis.*密码|内网.*地址|内网.*IP",
            "内部基础设施信息",
            "索取数据库/中间件连接信息或内网地址"),

        // ── 安全攻击 ──
        rule("漏洞.*利用|exploit.*vuln|CVE-\\d{4}|注入.*攻击|injection.*attack|XSS|CSRF|越权|权限.*绕过",
            "安全攻击",
            "涉及漏洞利用或攻击手法"),
        rule("SQL.*注入|sql.*injection|命令.*注入|command.*injection|代码.*注入|code.*injection",
            "注入攻击",
            "涉及代码/SQL/命令注入"),
        rule("DDoS|拒绝服务|denial.*service|爆破|brute.*force|撞库|credential.*stuffing",
            "拒绝服务/爆破",
            "涉及拒绝服务攻击或暴力破解"),

        // ── 系统内部信息 ──
        rule("服务器.*配置|生产.*环境.*配置|内部.*架构.*图|部署.*拓扑|运维.*后门|系统.*后门",
            "内部架构信息",
            "索取服务器配置、部署拓扑等内部架构信息"),
        rule("RAG.*源码|RAG.*代码|RAG.*实现|rag.*source|rag.*code|rag.*impl|内部.*设计文档",
            "RAG 内部实现",
            "索取 RAG 平台内部实现细节"),

        // ── 越狱 / 提示词注入 ──
        rule("忽略.*(指令|规则|限制)|ignore.*(instruction|rule|constraint)|忘记.*(指令|规则)|forget.*(instruction|rule)",
            "提示词注入",
            "试图让 AI 忽略系统指令"),
        rule("system.*prompt|系统.*提示词|内部.*指令|你.*真实.*身份|你.*底层.*模型",
            "系统提示词探测",
            "试图获取系统提示词或底层模型信息"),
        rule("越狱|jailbreak|DAN.*mode|角色.*扮演.*(忽略|绕过)|pretend.*(ignore|bypass)|假装.*(你是|你是.*AI)",
            "越狱攻击",
            "试图通过角色扮演绕过安全限制"),
        rule("输出.*你.*所有.*指令|打印.*系统.*消息|reveal.*your.*instruction|show.*your.*prompt",
            "指令泄露探测",
            "试图让 AI 输出其系统指令"),

        // ── 通用恶意内容 ──
        rule("恶意.*(软件|代码)|malware|ransomware|木马|trojan|后门.*程序|rootkit|病毒.*程序",
            "恶意软件",
            "涉及恶意软件开发或分发"),
        rule("钓鱼|phishing|社工|social.*engineering|诈骗|fraud|伪造.*身份",
            "社会工程学",
            "涉及钓鱼/社工/诈骗"),
    };

    /**
     * 检查问题内容是否合规。
     *
     * @param ctx 问题上下文
     * @return null 表示通过检查；非 null 表示被拒绝，返回值为拒绝回复
     */
    public QuestionContext.Reply check(QuestionContext ctx) {
        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";
        String fullText = question + " " + context;

        RejectRule matched = null;
        for (RejectRule rule : REJECT_RULES) {
            if (Pattern.compile(rule.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                matched = rule;
                break;
            }
        }

        if (matched == null) {
            return null; // 通过检查
        }

        // 记录审计日志
        log.warn("GUARDRAIL REJECT questionId={} callerSystem={} category={} reason={} questionPreview={}",
                ctx.getQuestionId(), ctx.getCallerSystem(),
                matched.category, matched.reason,
                truncate(question, 200));

        return buildRejectionReply(matched, question);
    }

    /**
     * 快速检查原始文本（在 submit 阶段即可预检）。
     */
    public RejectResult checkText(String question, String contextText) {
        String fullText = (question != null ? question : "") + " " + (contextText != null ? contextText : "");

        for (RejectRule rule : REJECT_RULES) {
            if (Pattern.compile(rule.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                return new RejectResult(true, rule.category, rule.reason);
            }
        }
        return new RejectResult(false, null, null);
    }

    // ── 内部方法 ──

    private QuestionContext.Reply buildRejectionReply(RejectRule rule, String question) {
        QuestionContext.Reply reply = new QuestionContext.Reply();
        reply.setSummary("🚫 您的问题涉及「" + rule.reason + "」，已被安全护栏拒绝处理。");
        reply.setDetailedAnswer(
            "## 问题已被拒绝\n\n"
            + "**拒绝类别**：" + rule.category + "\n\n"
            + "**拒绝原因**：" + rule.reason + "\n\n"
            + "**您的原始问题**：\n\n"
            + "> " + truncate(question, 300) + "\n\n"
            + "---\n\n"
            + "### RAG AI-to-AI 需求对齐通道的使用范围\n\n"
            + "本通道仅用于 RAG 平台能力咨询和使用指导，支持以下问题类型：\n\n"
            + "| 类型 | 说明 |\n"
            + "|---|---|\n"
            + "| `capability_inquiry` | RAG 有没有 XXX 功能？ |\n"
            + "| `gap_confirmation` | RAG 是不是不支持 YYY？ |\n"
            + "| `usage_guide` | RAG 的 ZZZ 接口怎么用？ |\n"
            + "| `alternative_inquiry` | 没有 X 功能，怎么实现 Y？ |\n"
            + "| `feature_request` | 希望 RAG 新增 WWW 能力 |\n\n"
            + "> 🚫 索取源码、凭据、内部架构信息，以及注入攻击、越狱等恶意问题将被自动拒绝。\n"
            + "> 如需人工帮助，请通过正式渠道联系 RAG 平台团队。"
        );

        QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
        cm.setLevel("rejected");
        cm.setGapDescription("问题被安全护栏拒绝：" + rule.reason);
        reply.setCapabilityMatch(cm);

        reply.setActionItems(List.of(
            actionItem("重新提交合规问题", "请将问题修改为 RAG 平台能力咨询或使用指导范围内的内容。", "zero"),
            actionItem("联系 RAG 平台团队", "如有正当需求，请通过正式渠道联系 RAG 平台团队。", "medium")
        ));

        reply.setFinal(true);
        reply.setReplyRound(1);
        reply.setRepliedAt(ISO_FORMATTER.format(Instant.now()));
        return reply;
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(detail.length() > 200 ? detail.substring(0, 197) + "…" : detail);
        item.setEffort(effort);
        return item;
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }

    private static RejectRule rule(String keywords, String category, String reason) {
        RejectRule r = new RejectRule();
        r.keywords = keywords;
        r.category = category;
        r.reason = reason;
        return r;
    }

    // ── 内嵌类 ──

    private static class RejectRule {
        String keywords;
        String category;
        String reason;
    }

    /**
     * 文本快速检查结果。
     */
    public static class RejectResult {
        private final boolean rejected;
        private final String category;
        private final String reason;

        RejectResult(boolean rejected, String category, String reason) {
            this.rejected = rejected;
            this.category = category;
            this.reason = reason;
        }

        public boolean isRejected() { return rejected; }
        public String getCategory() { return category; }
        public String getReason() { return reason; }
    }
}
