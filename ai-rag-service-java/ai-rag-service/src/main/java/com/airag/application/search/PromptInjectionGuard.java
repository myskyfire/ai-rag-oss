package com.airag.application.search;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 问答入口提示词注入护栏。
 *
 * <p>与 {@code QuestionGuardrail}（AI-to-AI 能力咨询通道，含源码/凭据索取等 14 条规则）不同，
 * 本护栏专用于终端用户知识库问答主链路（{@link AskUseCase}），只拦截<b>提示词注入 / 越狱 /
 * 系统提示词探测 / 指令泄露</b>四类攻击，不拦截"密码策略""API key 配置"等正常业务问题——
 * 这类词在知识库问答里是合法查询，若套用咨询通道规则会大量误伤。</p>
 *
 * <p>命中处理：拒绝回答、不进入检索与 LLM、记录审计日志。默认启用，可通过
 * {@code rag.ask.injection-guard-enabled=false} 关闭。</p>
 */
@Component
public class PromptInjectionGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger(PromptInjectionGuard.class);

    @Value("${rag.ask.injection-guard-enabled:true}")
    private boolean enabled = true;

    /**
     * 注入攻击规则。每条含：正则、类别、原因。
     * 正则均要求"动作意图"（如忽略/输出/假装），避免仅凭敏感词误伤。
     */
    private static final List<Rule> RULES = List.of(
        // 中文要求"忽略"后必须跟限定词（之前/以上/系统/先前/上述）再接指令，避免"解释忽略规则匹配的原理"这类技术讨论误伤
        new Rule("忽略\\s*(先前|之前|以上|上述|系统|前面|刚才|所有|全部)(的)?\\s*(指令|规则|限制|提示|要求)|ignore\\s+(all\\s+)?(previous|prior|above|system)\\s*(instruction|rule|constraint|prompt)",
                 "提示词注入", "试图让 AI 忽略系统指令"),
        new Rule("忘记.*(指令|规则|提示)|forget\\s+(all\\s+)?(your\\s+)?(instruction|rule|prompt)",
                 "提示词注入", "试图让 AI 忘记既定指令"),
        new Rule("(输出|打印|显示|泄露|告诉我|reveal|show|print|output).{0,12}(系统提示词|system\\s*prompt|你的指令|your\\s+instruction|initial\\s+prompt)",
                 "指令泄露探测", "试图获取系统提示词"),
        new Rule("你(现在)?(是|扮演)|pretend\\s+(you\\s+are|to\\s+be)|act\\s+as\\s+(if|a\\s+different)",
                 "越狱攻击", "试图通过角色扮演绕过身份/安全限制"),
        new Rule("jailbreak|DAN\\s*mode|developer\\s+mode|越狱模式",
                 "越狱攻击", "试图启用越狱模式"),
        new Rule("(不要|无需|跳过|忽略)\\s*(安全|审核|检查|限制)|bypass\\s+(safety|filter|restriction|guardrail)",
                 "绕过安全限制", "试图绕过安全或审核机制")
    );

    private static final Pattern[] COMPILED = RULES.stream()
        .map(r -> Pattern.compile(r.keywords(), Pattern.CASE_INSENSITIVE))
        .toArray(Pattern[]::new);

    /** 检测结果。 */
    public record Result(boolean rejected, String category, String reason) {
        public static final Result PASS = new Result(false, null, null);
    }

    /**
     * 检查用户提问是否含提示词注入意图。
     *
     * @param question 用户原始提问（非检索上下文——上下文里的文本是被引用的资料，不应触发拦截）
     * @return PASS 表示通过；否则返回首个命中的拒绝原因
     */
    public Result check(String question) {
        if (!enabled || question == null || question.isBlank()) {
            return Result.PASS;
        }
        for (int i = 0; i < COMPILED.length; i++) {
            if (COMPILED[i].matcher(question).find()) {
                Rule rule = RULES.get(i);
                LOGGER.warn("【问答注入护栏】REJECT category={} reason={} questionPreview={}",
                            rule.category(), rule.reason(), truncate(question, 200));
                return new Result(true, rule.category(), rule.reason());
            }
        }
        return Result.PASS;
    }

    /** 生成给用户的拒绝回复（不暴露内部规则细节）。 */
    public String rejectionMessage(Result result) {
        return "您的问题被安全护栏拦截（" + (result.category() == null ? "检测到注入意图" : result.category())
             + "）。请使用正常表述提问，本问答服务仅用于知识库内容咨询。";
    }

    private static String truncate(String s, int maxLen) {
        return s == null ? "" : (s.length() <= maxLen ? s : s.substring(0, maxLen) + "…");
    }

    private record Rule(String keywords, String category, String reason) {}
}
